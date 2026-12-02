# 지휘자 실행 흐름과 서비스 메서드

현재 작업 코드 기준 문서입니다. 아직 적용하지 않은 Advisor 확장안과 현재 동작을 구분합니다.

## 1. 전체 구조

지휘자는 하나의 Run에서 사건 자료를 검토하고 정책 도구를 호출한 뒤 다음 행동을 결정합니다.
HTTP 요청은 Run 접수 후 반환하고, 실제 실행은 기본 `applicationTaskExecutor`가 담당합니다.
같은 Run 안에서는 모델 요청과 도구 호출을 순서대로 처리합니다.

```text
사건 등록 / 요구사항 수정 / 추가 질문 답변
  → OrchestratorRunService.enqueue()
  → 트랜잭션 커밋
  → OrchestratorDispatchService.dispatchCommitted()
  → applicationTaskExecutor
  → OrchestratorRunWorker.execute()
  → DefaultOrchestratorEngine.execute()
  → OrchestratorDecisionAgent.decide()
      → Responses API 요청
      → 모델이 요청한 review_case / review_policy 실행
      → 도구 결과를 포함해 Responses API에 후속 요청
      → 최종 OrchestratorDecision 반환
  → 서비스에서 최종 검증
  → OrchestratorCompletionService.complete()
  → 최종 상태 SSE 전달
```

각 파일의 기본 경로는 `src/main/java/com/teamrefund/gre/`입니다.

지휘자 서비스는 기능별 하위 패키지로 구성합니다. 테스트도 같은 패키지 구조를 따릅니다.

```text
service/orchestrator/
├── execution/   실행 지휘·실행기 제출·Worker·상태 및 판단 검증
│   ├── DefaultOrchestratorEngine
│   ├── OrchestratorDispatchService
│   ├── OrchestratorRunWorker
│   └── OrchestratorValidationService
├── run/         Run 등록·재실행·조회·완료 저장·등록 이벤트
│   ├── OrchestratorRunService
│   ├── OrchestratorRunQueryService
│   ├── OrchestratorCompletionService
│   └── OrchestratorRunQueuedEvent
├── context/     사건 컨텍스트·소유자 조회·메모리 단계 상태
│   ├── OrchestratorContextService
│   └── OrchestratorStateService
├── policy/      정책 검토 연결·결과 저장 트랜잭션
│   ├── OrchestratorPolicyService
│   └── OrchestratorPolicyPersistenceService
└── event/       SSE 구독·전송·연결 유지
    └── OrchestratorEventService
```

## 2. 요청 접수와 Run 등록

| 시작 업무 | 실제 서비스 메서드 | 처리 내용 |
| --- | --- | --- |
| 사건 최초 등록 | `CaseRegistrationService.registerCase()` | 사건·최초 요구사항 이력을 저장하고 `CASE_CREATED` Run 등록, 사건을 `ANALYZING`으로 변경 |
| 요구사항 수정 | `CaseRequirementService.submitRequirementUpdate()` | 변경 내용을 저장하고 `USER_INFO_UPDATED` Run 등록 |
| 추가 질문 답변 | `CaseInteractionService.answer()` | 답변·증빙 연결을 검증하고 저장한 뒤 `USER_INFO_UPDATED` Run 등록 |
| 공통 Run 등록 | `OrchestratorRunService.enqueue()` | `PENDING` Run 저장, 이전 활성 Run과 미응답 질문 취소, 실행 이벤트 발행 |

접수 응답과 AI 완료는 별개입니다. 비동기 접수 API는 202와 식별자를 반환하고,
프론트는 반환된 `runId`로 상태를 조회하거나 SSE를 구독합니다.

`enqueue()`는 새 Run 저장에 성공했을 때 같은 사건의 다른 `PENDING`·`PROCESSING` Run을
`CANCELLED`로 바꿉니다. 중복 트리거로 새 Run이 삽입되지 않으면 null을 반환합니다.
답변 서비스 등 호출 측은 기존 트리거 조회를 통해 중복 요청을 처리합니다.

## 3. 커밋 이후 비동기 실행

소스: [OrchestratorDispatchService.java](../../src/main/java/com/teamrefund/gre/service/orchestrator/execution/OrchestratorDispatchService.java)

| 메서드 | 책임 |
| --- | --- |
| `dispatchCommitted()` | 커밋 이후 취소된 Run의 SSE 알림을 보내고 새 Run 실행 요청 |
| `dispatch()` | 실행기에 작업 제출. 메모리의 `submittedRunIds`로 대기 작업까지 중복 제출 방지 |
| `recover()` | 서버 기동 시 중단된 실행을 복구하고 대기 Run 제출 시작 |
| `dispatchPending()` | 3초마다 DB의 `PENDING` Run을 조회해 누락·거절된 제출 재시도 |

별도 메시지 브로커를 쓰는 구조는 아닙니다. DB가 실행 대기 상태를 보관하고,
TaskExecutor가 실제 Java 작업을 실행합니다. 최종 실행 선점은 DB에서 처리합니다.
단일 서버 기준이며, `FAILED` Run을 자동 재실행하지 않습니다.

## 4. Worker의 실행 수명 관리

소스: [OrchestratorRunWorker.java](../../src/main/java/com/teamrefund/gre/service/orchestrator/execution/OrchestratorRunWorker.java)

`execute(runId)`는 다음 순서로 동작합니다.

1. `OrchestratorRunDao.claimPending()`으로 `PENDING → PROCESSING` 선점. 선점 실패 시 종료.
2. `OrchestratorStateService.start()`로 메모리 진행 상태 준비 후 SSE 알림.
3. `prompts/orchestrator/system.st` 읽기.
4. `OrchestratorContextService.load()`로 사건의 현재 DB 정보를 읽어 `OrchestratorState` 구성.
5. `DefaultOrchestratorEngine.execute()` 호출. 진행 콜백으로 `recordProgress()` 전달.
6. 엔진 성공 시 `OrchestratorCompletionService.complete()` 호출.
7. 취소는 정상 중단으로 처리. 그 외 예외는 `recordFailure()`에서 실패 상태 기록.
8. `finally`에서 메모리 상태 제거 후 DB의 최종 상태를 SSE로 전달.

`recordProgress()`는 취소 확인 → 메모리 단계 갱신 → DB 스냅샷 저장 → SSE 알림 순서입니다.
DB 저장에 실패하면 진행 중인 실행으로 예외를 전파합니다.

## 5. 사건 상태 객체 구성

`OrchestratorContextService.load(caseId)`는 읽기 전용 트랜잭션에서 다음 값을 조회합니다.

- 사건 유형·판매자·구매 사이트·주문 정보·원화 정수 금액
- 최신 요구사항. 없으면 최초 등록 요구사항
- 답변된 사용자 질문의 응답과 출처 ID
- 연결된 증빙 ID와 이메일 ID

처음부터 이메일 본문과 파일 원문 전체를 지휘자에게 보내지는 않습니다.
사건 검토 도구가 필요한 상세 자료를 별도로 조회합니다.
새 Run은 현재 DB로 상태 객체를 다시 만들며, 이전 Run의 분석 결과를 이어받아 재개하지 않습니다.

## 6. 엔진의 역할과 서버 컨텍스트

소스: [DefaultOrchestratorEngine.java](../../src/main/java/com/teamrefund/gre/service/orchestrator/execution/DefaultOrchestratorEngine.java)

`execute()`는 `validateState()`와 소유자 확인 후 지휘자 단계를 `PROCESSING`으로 기록하고,
`createToolContext()`에서 도구 실행에 필요한 서버 정보를 주입합니다.

| 컨텍스트 | 용도 |
| --- | --- |
| `loginId` | 사건 자료 접근 권한 확인 |
| `AgentExecutionContext` | 현재 Run·사건·단계 식별 |
| `CHECK_CANCELLATION` | `OrchestratorRunService.throwIfCancelled()` 실행 |
| 진행 콜백 | 단계 저장과 SSE 알림 |
| 사건 검토 결과 콜백 | 현재 상태에 결과 반영 후 사건 일치 검증 |
| `OrchestratorState` | 정책 도구가 현재 사건 검토 결과를 읽고 정책 결과 반영 |

사용자·Run·사건 범위를 모델의 도구 인수로 결정하지 않습니다.
사건 검토 결과가 갱신되면 이전 입력으로 만든 정책 결과는 현재 상태에서 제거합니다.

## 7. 지휘자 모델과 도구 실행 루프

소스: [OrchestratorDecisionAgent.java](../../src/main/java/com/teamrefund/gre/ai/orchestrator/OrchestratorDecisionAgent.java)

`decide()`는 상태 객체를 첫 사용자 입력으로 만들고, 최대 8라운드 동안 다음 과정을 반복합니다.

1. 취소 확인.
2. `requestResponse()`에서 Responses API 요청.
3. 취소 재확인 후 `requireCompletedOutput()`에서 응답 완료 여부 확인.
4. 반환된 output 전체를 대화 입력에 순서대로 추가.
5. `executeTools()`에서 `function_call`을 찾아 등록된 도구를 순차 실행.
6. 도구 반환값을 해당 `call_id`의 `function_call_output`으로 추가하고 다음 라운드 진행.
7. 도구 호출이 없으면 `readDecision()`에서 `output_text`를 모아 최종 판단 객체로 변환.

응답은 `Map<String, Object>`, output과 content 항목은 `List<Map<String, Object>>`로 처리합니다.
최종 JSON은 `BeanOutputConverter<OrchestratorDecision>`로 변환합니다.

`requestResponse()`의 주요 설정은 다음과 같습니다.

| 설정 | 의미 |
| --- | --- |
| `instructions` | 지휘자 프롬프트와 판단 객체 출력 형식 |
| `reasoning.effort` | 환경변수로 지정한 추론 수준 |
| `parallel_tool_calls=false` | 병렬 도구 호출 비활성화 |
| `store=false` | API 응답 저장 비활성화 |
| `include=reasoning.encrypted_content` | 후속 요청에서 추론 정보를 이어 전달하기 위한 암호화된 값 수신 |

`OrchestratorResponsesClient.create()`는 OpenAI SDK의 `client.responses().create()`를 호출합니다.
요청별 타임아웃은 2분이고, SDK의 일시 오류 재시도는 최대 2회입니다.
현재 지휘자는 Spring AI `ChatClient`·Advisor 체인을 사용하지 않습니다.

## 8. 사건 검토 도구

```text
CaseReviewTools.reviewCase()
  → CaseReviewService.review()
  → CaseReviewSourceService.load()
  → CaseReviewAgent.review()
  → CaseReviewValidationService.validateResult()
  → 도구 반환 및 현재 OrchestratorState에 결과 반영
```

- `CaseReviewSourceService.load()`는 사용자·Run·사건 소유권을 확인하고 이메일·증빙 설명·답변 자료를 조회합니다.
- `CaseReviewService.review()`는 입력 크기를 제한하고 진행 상태를 전달합니다. LLM 호출 중 DB 트랜잭션을 유지하지 않습니다.
- `CaseReviewAgent.review()`는 `prompts/case-review/system.st`와 조회 자료를 ChatClient에 전달합니다.
- `StructuredOutputValidationAdvisor`가 JSON 형식·스키마 오류를 최대 한 번 교정 요청합니다.
- 정상 응답의 `safeErrorCode: null`은 검증 스키마에서 허용합니다.
- 서비스가 사건 ID·상태·필수 필드·자료 ID·사실 출처를 최종 검증합니다.
- 별도의 수동 교정 메서드와 오류 코드 전달용 모델 오버로드는 제거했습니다.
- 모델이 사실에 `verified=true`를 주더라도 서비스는 false로 바꿉니다. 모델 인용만으로 객관적 검증을 인정하지 않습니다.

복구되지 않은 모델·결과 오류는 안전한 `FAILED / CASE_REVIEW_FAILED` 결과로 반환합니다.
자료 조회의 소유권 오류와 진행 콜백의 저장 오류는 이 실패 결과로 숨기지 않고 상위로 전달합니다.

## 9. 정책 검토 도구

```text
PolicyReviewTools.reviewPolicy()
  → OrchestratorPolicyService.review()
  → PolicyReviewAgent.reviewPolicy()
  → OrchestratorPolicyPersistenceService.save()
  → PolicyReviewAgent.saveReviewResult()
  → 현재 OrchestratorState에 정책 결과 반영
```

`OrchestratorPolicyService.review()`는 성공한 사건 검토 결과가 있는지 확인하고 이를 정책 입력으로 사용합니다.
현재 지원 대상은 eBay입니다. 지원하지 않는 사이트는 `NOT_ASSESSED`로 반환합니다.
실제 모델 검토 후 별도 저장 서비스가 짧은 트랜잭션에서 사건 → Run 순서로 잠그고,
현재 Run이 `PROCESSING`인지 확인한 뒤 정책 결과를 저장합니다.

같은 상태 객체에 정책 결과가 이미 있으면 `PolicyReviewTools.reviewPolicy()`는 이를 반환합니다.
`FAILED` 결과도 같은 도구를 반복 실행하지 않습니다.
정책 결과는 최종 Run 완료 전에 별도 트랜잭션으로 저장될 수 있습니다.

## 10. 최종 판단 검증과 완료 저장

모델 반환 후 `DefaultOrchestratorEngine.execute()`가 수행하는 작업입니다.

1. 사건 검토가 실패했으면 `CASE_REVIEW_FAILED` 예외 발생.
2. `DRAFT_EMAIL` 이외 행동의 `draftPurpose`는 null로 정리.
3. `OrchestratorValidationService.validateDecision()`으로 행동·판단 근거·증빙 ID·질문 개수 검증.
4. 정책 실패이면 `POLICY_REVIEW_FAILED` 예외 발생.
5. `FINISH_RUN`이면 실제 사건 검토와 정책 검토 결과가 존재하는지 확인.
6. 상태에 판단과 추가 질문을 반영하고 지휘자 단계를 완료로 기록.
7. `createResult()`에서 판단과 실제 하위 검토 결과를 직렬화.

`OrchestratorCompletionService.complete()`는 별도 트랜잭션에서 사건 → Run 순서로 잠급니다.
Run이 더 이상 `PROCESSING`이 아니면 결과를 반영하지 않습니다.
`REQUEST_USER_INFO`이면 질문 하나의 필드와 선택지를 검증하고 `case_interactions`에 저장합니다.
사건 상태를 `NEED_USER_INFO`로 바꾸고 상태 이력을 남깁니다.
마지막으로 단계·판단·검토 결과·질문 스냅샷을 저장하면서 Run을 `COMPLETED`로 바꿉니다.

저장하는 `result_data`의 기본 구조는 다음과 같습니다.

```json
{
  "steps": [],
  "result": {
    "decision": {},
    "caseReviewResult": {},
    "policyReviewResult": {}
  },
  "requiredInformation": []
}
```

하위 결과가 없으면 해당 키는 생략됩니다. 단계 진행 중에는 `steps` 스냅샷만 저장됩니다.
Run 완료가 환불 사건 해결이나 이메일 작성·발송 완료를 의미하지는 않습니다.

## 11. SSE와 프론트 조회

| API | 연결 메서드 |
| --- | --- |
| `GET /api/orchestrator-runs/{runId}` | `OrchestratorRunController.getRun()` → `OrchestratorRunQueryService.getRun()` |
| `GET /api/orchestrator-runs/{runId}/events` | `OrchestratorRunController.streamEvents()` → `OrchestratorEventService.subscribe()` |

`subscribe()`는 소유권 확인 후 현재 상태를 바로 보냅니다.
`publish()`는 `run-updated` 이벤트로 현재 상태 스냅샷을 보내며,
`COMPLETED`·`FAILED`·`CANCELLED`이면 해당 SSE 구독을 종료합니다.
`heartbeat()`는 15초마다 keepalive 주석을 보내 연결을 유지합니다.

SSE 응답은 `runId`, `caseId`, `status`, `nextAction`, `steps`, `safeErrorCode`입니다.
모델 토큰 스트리밍이 아니며, 단계 설명도 서버의 고정된 안전한 진행 문구입니다.
추론 암호문·도구 호출 원문·모델 응답 원문은 SSE로 전달하지 않습니다.
암호화된 추론 정보는 서버가 해독해 읽는 분석 결과가 아니라 다음 모델 요청에 이어 보내는 값입니다.
재접속 시 과거 이벤트 전체를 재생하지 않고 현재 상태를 다시 전달합니다.

## 12. 취소와 새 Run

요구사항 수정이나 답변으로 새 Run이 등록되면 이전 활성 Run을 취소하고 최신 DB 정보로 처음부터 실행합니다.
프론트가 기존 작업 스레드의 상태 객체를 직접 수정하는 방식은 아닙니다.

- 지휘자 모델 요청 전후, 도구 실행 전후, 진행 저장 시 취소를 확인합니다.
- `OrchestratorRunCancelledException`은 Worker에서 정상 중단으로 처리합니다.
- Spring 도구 콜백이 취소 예외를 감싼 경우에도 원래 취소 예외를 꺼내 전달합니다.
- 취소된 Run의 늦은 진행 저장·최종 완료·정책 저장은 상태 검사로 차단합니다.
- 이미 진행 중인 외부 HTTP 요청을 강제로 끊지는 않습니다. 요청 반환 후 다음 확인 지점에서 종료합니다.
- 이미 커밋된 정책 결과 등 이전 트랜잭션까지 일괄 롤백하지는 않습니다.

## 13. 현재 오류 처리와 미적용 범위

| 구간 | 현재 동작 |
| --- | --- |
| 지휘자 통신 오류 | SDK가 일시 오류를 최대 2회 재시도 |
| 사건 검토 JSON 형식·스키마 오류 | Advisor가 최대 1회 교정 |
| 사건 검토 출처·사건 불일치 | 서비스 검증 실패. 수동 교정 없이 실패 결과 반환 |
| 지휘자 최종 JSON 변환·판단 규칙 오류 | `AI_RESPONSE_INVALID`로 실패 기록 후 사용자 재실행 허용 |
| 도구 실행 오류 | 취소는 정상 중단, 그 외는 실패 전파 또는 도구의 안전한 실패 결과 |
| 실행기 제출 거절 | `PENDING` 유지 후 주기적 재제출 |
| 서버 중단 | 기동 복구 시 중단된 실행을 처음부터 재실행 |

Responses를 ChatModel 어댑터로 감싸 지휘자에도 Advisor를 연결하는 방안은 아직 구현하지 않았습니다.
따라서 지휘자 JSON·질문 규칙의 자동 교정과 교정 시 도구 재실행 차단 전용 경로도 아직 없습니다.
현재 단계에서는 이메일 작성·이미지 분석 도구가 지휘자에 연결되어 있지 않습니다.
추가 질문 이외 행동의 완료·실패 후 사건 상태 전환 규칙도 추후 검토 대상입니다.

DB 장애 등으로 실패 기록 자체가 실패하는 상황의 복구 강화는 별도 과제로 남아 있습니다.

## 14. 복구 가능한 실패의 재실행

`POST /api/orchestrator-runs/{runId}/retry`는
`OrchestratorRunController.retry()` → `OrchestratorRetryService.retry()` →
`registerPendingRun()`로 연결됩니다. 요청 본문은 없습니다.

다음 오류 코드로 실패한 Run만 새 실행을 등록할 수 있습니다.

| 코드 | 분류 |
| --- | --- |
| `AI_REQUEST_FAILED` | SDK 재시도를 소진한 연결 오류 또는 HTTP 408·409·429·5xx |
| `AI_RESPONSE_INVALID` | 최종 판단 JSON 변환 실패 또는 모델이 생성한 판단·질문 규칙 오류 |

권한·증빙 출처 검증 실패, DB 오류, API 인증·설정 오류, 분류되지 않은 예외는 재실행을 허용하지 않습니다.
오류를 구분할 수 없는 과거 `ORCHESTRATOR_EXECUTION_FAILED`도 자동으로 허용하지 않습니다.
사건 검토의 JSON 변환 오류와 하위 도구의 통신 오류도 식별 가능한 경우 같은 코드로 전달합니다.

재실행 서비스는 활성 사용자와 소유권을 확인하고 사건 행을 잠근 뒤,
최신 Run이 재실행 가능한 `FAILED`인지와 사건이 종료되지 않았는지를 검사합니다.
기존 실패 Run의 상태·결과를 보존하면서 새 `PENDING` Run을 만듭니다.
트리거 유형은 원래 값을 유지하고 키는 `retry:{실패 Run ID}`로 생성합니다.
동일 실패의 재시도 요청은 이미 생성한 Run을 반환하며, 그 이후 다른 Run이 등록되어 있으면 409입니다.
재시도한 Run도 복구 가능한 오류로 실패하면 그 새 Run ID를 대상으로 다시 요청할 수 있습니다.

응답은 HTTP 202와 다음 본문입니다. 중복 요청이면 기존 재시도 Run의 현재 상태를 반환합니다.

```json
{"runId": 42, "status": "PENDING"}
```

프론트는 반환된 새 Run ID로 조회·SSE 구독을 전환합니다.
Run 조회와 SSE에 추가된 `retryable`은 해당 실패 코드의 재실행 가능성을 나타냅니다.
최신 Run 여부와 사건 상태는 재실행 요청 시 서버가 최종 확인하므로, 상태 변경에 따라 409가 반환될 수 있습니다.
서버가 실패 Run을 무한 자동 등록하지는 않습니다.

### 재실행 응답과 검증

| HTTP 상태 | 의미 |
| --- | --- |
| 202 | 새 Run 접수 또는 동일 실패에 대해 이미 접수한 Run 반환 |
| 404 | 본인이 조회할 수 있는 Run 또는 사건이 없음 |
| 409 | `ORCHESTRATOR_RETRY_CONFLICT`: 재실행 불가 오류, 최신 Run 아님, 실패 상태 아님, 종료된 사건 |

DB 컬럼을 추가하지 않고 기존 `error_message`에 안전한 분류 코드를 저장합니다.
조회·SSE의 `retryable`은 해당 코드와 `FAILED` 상태를 기준으로 계산합니다.

검증은 `OrchestratorFailureTest`, `OrchestratorRunRetryTest`,
`OrchestratorRunWorkerTest`, `OrchestratorEventServiceTest`와 모델·사건 검토 테스트에서 수행합니다.
통신 오류 분류, 복구 불가 오류 차단, 소유권, 최신 Run, 중복 요청, 202 응답,
SSE의 재실행 표시와 JSON 오류 코드 전달을 검증했습니다.
`spotlessApply build`가 통과했으며 외부 API·실행 DB를 사용하는 조건부 테스트는 별도로 실행해야 합니다.

## 15. 서비스 책임 통합

- `OrchestratorRunService`에서 Run 등록·취소 확인·재실행을 관리합니다. 기존 `OrchestratorRetryService`는 제거했습니다.
- `OrchestratorContextService`에서 사건 컨텍스트 구성과 Run 소유자 조회(`requireLoginId()`)를 담당합니다. 기존 `OrchestratorOwnerService`는 제거했습니다.
- `retry()`는 외부에서 호출되는 트랜잭션 메서드입니다. 내부 `registerPendingRun()` 호출은 이미 시작된 트랜잭션을 사용하며 자기 호출로 새 트랜잭션이 생긴다고 가정하지 않습니다.
- 정책 결과 저장과 최종 완료 저장은 외부 모델 호출과 분리된 트랜잭션을 유지하기 위해 별도 서비스로 남깁니다.
