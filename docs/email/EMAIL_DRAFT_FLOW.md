# GRE 이메일 초안 작성 흐름

오케스트레이터가 판매자에게 메일을 보낼 필요가 있다고 판단하면 이메일 초안 에이전트가 제목과 본문을 생성합니다. 사용자는 저장된 초안을 열어 직접 편집하거나 AI에 수정을 요청한 뒤 승인할 수 있습니다. [정책 검토 흐름](../policyrag/POLICY_REVIEW_FLOW.md) · [이메일 승인과 발송 흐름](EMAIL_SEND_FLOW.md)

## 전체 실행 흐름

1. **초안 작성 여부를 확인합니다.** 오케스트레이터는 사건·정책 검토 결과와 최신 판매자 회신 상태를 확인합니다.
2. **최초 초안을 생성합니다.** 에이전트가 생성 도구를 호출해 제목과 본문을 만들고, Run 완료 처리에서 초안과 첨부를 저장합니다.
3. **초안을 편집하고 승인합니다.** 사용자는 직접 편집하거나 AI 수정안을 적용한 뒤 화면 내용을 저장하거나 승인합니다.

## 1. 최초 이메일 초안을 생성하고 저장하기

### 최초 생성과 저장 코드 흐름

**최초 초안 생성**

```mermaid
flowchart LR
    A["DefaultOrchestratorEngine"] --> B["EmailDraftAgent.run()"] --> C["EmailDraftGenerationTool.generate()"]
    A -->|회신 대기 등| W["초안 작성 생략"]
    C -->|제목·본문 검증 실패| F["생성 실패"]
```

**검증과 저장**

```mermaid
flowchart LR
    A["validateGeneratedDraft() · 취소 확인"] --> B["OrchestratorCompletionService"] --> C["saveGeneratedDraft() · 초안과 첨부 저장"]
    C --> S["사건 승인 대기"]
```

### 생성 조건과 모델 입력

`DefaultOrchestratorEngine`은 `DRAFT_EMAIL` 판단 뒤 판매자 회신 상태를 다시 확인합니다. 이미 발신했고 회신을 기다리는 사건에서 후속 메일을 작성하려면 `FOLLOW_UP` 목적, 사건·정책 검토 결과, 최신 발신 메일을 검토했다는 기록이 필요합니다. 조건이 맞지 않으면 회신 대기로 전환할 수 있으며, 검토 도중 판매자의 회신이 확인된 후속 메일은 Run 종료로 전환합니다.

작성 경로에 들어가면 서버가 판매자 이메일, 초안 목적, 언어(`en`), 중복 제거한 첨부 증빙 ID를 정합니다. `EmailDraftAgent.run()`은 `generate` 도구 호출을 필수로 설정하고 병렬 도구 호출을 끕니다. 도구는 실행별 입력과 생성 결과를 `ToolContext`에 담으며, 성공 결과가 이미 있으면 같은 실행에서 재사용합니다.

| 프롬프트 입력 | 선별 기준 |
| --- | --- |
| 기본 사건 정보 | 판매처, 주문번호, 구매일, 결제금액, 요청사항 |
| 사건 검토 결과 | 완료된 검토의 요약, 사실 후보와 출처 유형·검증 여부, 불확실성 |
| 정책 검토 결과 | 조항 ID로 연결되는 `APPLICABLE`·`UNCERTAIN` 조항의 원문과 적용 사유, 부족한 정보 |
| 작성 조건 | 목적, 언어, 첨부 개수 |

`generate`는 [최초 초안 프롬프트](../../src/main/resources/prompts/email-draft-generate.md)로 모델을 호출하고, 구조화된 응답에서 제목·본문·요약·부족한 정보를 읽습니다. 제목과 본문은 필수입니다. 수신자와 첨부 ID는 서버가 만든 요청에서 가져옵니다.

### Run 완료와 저장

1. 엔진은 결과가 완료 상태이고 추가 확인 요청이 없으며 현재 사건과 일치하는지 검증합니다. 이후 Run 취소 여부를 다시 확인합니다.
2. 완료 서비스는 사건과 Run을 잠근 뒤 초안의 사건 ID와 판매자 이메일을 다시 검증합니다. 초안 행과 첨부 연결을 같은 트랜잭션에서 저장하고 Run 결과에 `emailDraftId`를 추가합니다.
3. 사건은 `WAITING_APPROVAL`, Run은 `COMPLETED`로 기록됩니다. 화면은 초안 ID로 상세를 조회할 수 있습니다. `EMAIL_DRAFT` 단계의 생성 완료 이벤트와 DB에 초안 ID가 저장되는 시점은 별개입니다.

모델 응답을 얻지 못하거나 제목·본문이 비어 있으면 초안 생성 실패로 처리합니다. 완료 처리 중 첨부가 사건 범위에 속하지 않거나 저장이 실패하면 트랜잭션이 롤백됩니다.

관련 구현은 [오케스트레이터 엔진](../../src/main/java/com/teamrefund/gre/service/orchestrator/execution/DefaultOrchestratorEngine.java), [이메일 초안 에이전트](../../src/main/java/com/teamrefund/gre/ai/EmailDraftAgent.java), [최초 생성 도구](../../src/main/java/com/teamrefund/gre/tool/email/EmailDraftGenerationTool.java), [완료 서비스](../../src/main/java/com/teamrefund/gre/service/orchestrator/run/OrchestratorCompletionService.java), [초안 저장](../../src/main/java/com/teamrefund/gre/service/email/EmailDraftTransactionService.java)에 있습니다.

## 2. 생성된 초안을 수정하고 승인하기

### AI 수정과 사용자 저장 코드 흐름

**AI 수정 요청**

```mermaid
flowchart LR
    A["EmailDraftController.createMessage()"] --> B["reviseDraftStream() · 소유권 및 DRAFT 확인"] --> C["EmailDraftAgent.reviseStream()"]
    C --> D["NDJSON delta"]
    B -->|편집 불가| F["요청 거절"]
```

**수정 결과 반환과 저장**

```mermaid
flowchart LR
    A["모델 응답 변환"] --> B["saveExchange() · 대화 저장"] --> C["NDJSON done"]
    A -->|변환 실패| F["NDJSON error"]
    B -->|저장 실패| F
    C --> U["사용자 저장 또는 승인"]
```

### AI 수정 요청과 화면 응답

`POST /api/email-drafts/{draftId}/messages`에 현재 편집 중인 제목·본문, 수정 지시, 언어를 보냅니다. 서비스는 사용자가 소유한 `DRAFT` 초안에서만 요청을 받습니다. 수정 모델은 현재 편집 내용, 사건의 기본 정보, 초안 목적과 저장된 정책 검토 결과를 참고합니다.

| NDJSON 이벤트 | 화면에 전달하는 내용 |
| --- | --- |
| `delta` | 모델이 작성하는 수정 요약의 일부 |
| `done` | 수정된 제목과 본문, 요약, 부족한 정보, 추가 확인 필요 여부, 저장된 AI 답변 메시지 ID |
| `error` | 스트림 처리 중 발생한 오류를 설명하는 메시지 |

추가 확인이 필요하면 현재 제목·본문을 유지하고 질문을 반환합니다. 교체할 제목이나 본문이 비어 있으면 해당 필드의 현재 값을 사용합니다. 모델 응답이 정상 종료되면 초안의 소유권과 상태를 다시 확인하고 사용자 지시와 AI 요약·질문을 대화 이력으로 저장한 뒤 `done`을 보냅니다. 따라서 스트리밍 도중 초안이 승인되어 편집 상태를 벗어나면 완료 이력 저장이 실패할 수 있습니다.

### 화면 내용 저장과 승인

| 사용자 행동 | API | 반영 내용 |
| --- | --- | --- |
| 초안 열기 | `GET /api/email-drafts/{draftId}` | 저장된 초안과 첨부 정보 조회 |
| AI 수정 이력 보기 | `GET /api/email-drafts/{draftId}/messages` | 저장된 사용자 지시와 AI 답변 조회 |
| 현재 편집 내용 저장 | `PUT /api/email-drafts/{draftId}` | 수신자·제목·본문과 요청에 포함된 첨부 반영 |
| 현재 편집 내용 승인 | `POST /api/email-drafts/{draftId}/approve` | 내용 저장과 함께 초안을 `FINALIZED`로 변경. 최신 초안이고 사건이 `WAITING_APPROVAL`이면 `WAITING_SEND`로 전환 |
| 번역 요청 | `POST /api/email-drafts/{draftId}/translation` | 요청에 담긴 제목과 본문의 번역 결과 반환 |

AI 수정의 `done`은 화면에서 적용할 수정안이 준비됐다는 뜻입니다. 초안의 제목·본문은 사용자가 저장하거나 승인할 때 DB에 반영됩니다. 실제 발송은 승인 후 별도의 `/send` 요청에서 시작합니다. [이메일 초안 승인과 발송 흐름](EMAIL_SEND_FLOW.md)

관련 구현은 [초안 API](../../src/main/java/com/teamrefund/gre/controller/email/EmailDraftController.java), [AI 수정 서비스](../../src/main/java/com/teamrefund/gre/service/email/EmailDraftRevisionService.java), [대화 이력 저장](../../src/main/java/com/teamrefund/gre/service/email/EmailDraftMessageService.java), [수정 프롬프트](../../src/main/resources/prompts/email-draft-revise.md)에 있습니다.

### 환불 확인용 후속 초안

환불 대기 중 사용자가 아직 환불받지 못했다고 기록하는 경로에서는 `CaseLifecycleService`가 정해진 영문 제목과 본문으로 후속 초안을 만들 수 있습니다. 이 경로도 동일한 초안 저장 서비스를 사용합니다. [사건 생명주기 서비스](../../src/main/java/com/teamrefund/gre/service/cases/CaseLifecycleService.java)
