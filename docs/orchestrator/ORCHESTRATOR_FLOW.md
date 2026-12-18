# GRE 오케스트레이터 AI 실행 흐름

GRE는 사건의 현재 상태와 확보한 자료를 읽고, 검토가 얼마나 진행됐는지 파악해 다음 행동을 정합니다. 검토 도중에는 화면에 진행 상황을 전달하고, 검토가 끝나면 사용자가 할 일이나 기다려야 할 상태를 저장합니다.

사건 상태는 대응이 어느 단계에 있는지 나타냅니다. Run 상태는 그 사건에 대해 요청한 분석 한 건이 대기 중인지, 실행 중인지, 종료됐는지를 나타냅니다. 예를 들어 분석 Run이 완료되면 사건은 추가 정보 입력이나 이메일 승인 대기 단계로 넘어갈 수 있습니다.

아래 구현 세부 사항은 백엔드 원격 `main`의 `d23ccb8` 기준입니다.

## 전체 실행 흐름

[오케스트레이터 AI 전체 시퀀스](ORCHESTRATOR_SEQUENCE.drawio) · [오케스트레이터 AI 클래스 다이어그램](ORCHESTRATOR_CLASS.drawio)

1. **분석을 요청합니다.** 사용자가 사건을 등록하거나, 추가 질문에 답하거나, 판매자 회신 분석을 요청하면 새 분석을 접수합니다.
2. **현재 사건 정보를 읽습니다.** 분석을 시작할 때 사용자의 요청과 답변, 확보한 자료, 판매자와 주고받은 내용을 확인합니다.
3. **사건의 진행도를 파악하고 다음 행동을 판단합니다.** 오케스트레이터 AI는 필요한 경우 사건 기록, 사진, 판매처 정책을 검토해 어떤 조치가 필요한지 제안합니다.
4. **판단을 확인하고 후속 조치를 남깁니다.** 최신 사건 정보와 검토 근거를 확인한 뒤, 추가 질문을 남기거나 이메일 초안을 만들어 사용자 승인을 기다립니다. 상황에 따라 판매자 답변이나 환불 여부를 확인할 때까지 기다립니다.
5. **분석하는 동안 화면에 진행 상황을 보여줍니다.** 분석이 끝나면 결과와 다음에 할 일을 보여줍니다. 사용자가 추가로 답하거나 판매자 회신 분석을 요청하면 최신 정보를 바탕으로 다시 검토합니다.

### 사건 상태

사건 상태는 환불 요청을 처리하는 전체 과정에서 현재 어느 단계에 있는지 보여줍니다. 같은 사건에서 여러 번 분석을 실행할 수 있으며, 분석 하나의 완료 후에도 사건은 승인이나 환불 확인을 기다릴 수 있습니다.

| 화면 표시 | 저장된 상태 | 의미 |
| --- | --- | --- |
| 등록됨 | `REGISTERED` | 사건이 접수됐습니다. |
| 분석 중 | `ANALYZING` | 사건을 분석하는 단계입니다. 개별 분석의 대기·진행·실패 여부는 Run 상태에서 확인합니다. |
| 추가 정보 입력 대기 | `NEED_USER_INFO` | 검토에 필요한 사용자 답변이나 증빙을 기다립니다. |
| 승인 대기 | `WAITING_APPROVAL` | 사용자가 이메일 초안을 검토하고 승인할 차례입니다. |
| 발송 대기 | `WAITING_SEND` | 승인된 이메일을 발송할 차례입니다. |
| 대응 중 | `IN_PROGRESS` | 판매자와의 대응을 이어가는 단계입니다. 발송 후 회신을 기다리는 경우도 여기에 해당합니다. |
| 환불 확인 대기 | `WAITING_REFUND` | 실제로 환불이 반영됐는지 사용자 확인이 필요합니다. |
| 해결됨 | `RESOLVED` | 사용자가 환불 완료를 확인했습니다. |
| 종료 | `CLOSED` | 사용자가 해결된 사건을 종료했습니다. |

예를 들어 이메일 초안 생성이 끝나면 Run은 **완료**, 사건은 **승인 대기**로 표시됩니다. 상태가 바뀌는 조건은 [사건 상태 전이](#사건-상태-전이)에서 확인할 수 있습니다. [화면 상태 표시 정의](../../../gre-frontend/features/cases/caseDisplay.js)

### 사건 상태 전이

분석 결과와 사용자 행동으로 이어지는 주요 전이입니다. 각 상태에 적용되는 구체적인 조건은 아래 표에 정리했습니다.

```mermaid
stateDiagram-v2
    direction TB
    state "분석 중" as Analyzing
    state "추가 정보 대기" as NeedInfo
    state "초안 승인 대기" as Approval
    state "메일 발송 대기" as Send
    state "사건 대응 중" as Active
    state "환불 확인 대기" as Refund
    state "환불 확인 완료" as Resolved
    state "사건 종료" as Closed
    [*] --> Analyzing : 사건 등록
    Analyzing --> NeedInfo : 추가 질문
    NeedInfo --> Analyzing : 답변 제출
    Analyzing --> Approval : 초안 저장 또는 승인 대기
    Approval --> Send : 초안 승인
    Send --> Approval : 승인 취소 또는 초안 수정
    Send --> Active : 발송 결과 저장
    Analyzing --> Active : 검토 종료 또는 회신 대기
    Analyzing --> Refund : 환불 여부 확인 요청
    Active --> Analyzing : 회신 분석
    Refund --> Analyzing : 수동 회신 분석
    Active --> Resolved : 환불 확인
    Refund --> Resolved : 환불 확인
    Resolved --> Closed : 사용자 종료
```

[편집 가능한 사건 상태 전이도](ORCHESTRATOR_CASE_STATE_TRANSITIONS.drawio)

## 분석 Run 상태

| 화면에서 읽는 상태 | 저장된 상태 | 의미 |
| --- | --- | --- |
| 대기 중 | `PENDING` | 분석 요청이 접수됐고 실행을 기다립니다. |
| 진행 중 | `PROCESSING` | 분석이 시작됐으며, 화면에서 현재 작업의 진행 메시지를 볼 수 있습니다. |
| 완료 | `COMPLETED` | 검토 결과와 후속 조치가 저장됐습니다. 화면에서 갱신된 사건 상태를 확인할 수 있습니다. |
| 실패 | `FAILED` | 실행 중 오류가 기록됐습니다. 조건을 충족하면 분석을 다시 요청할 수 있습니다. |
| 취소됨 | `CANCELLED` | 대기 중이거나 진행 중이던 분석이 새 요청으로 대체됐습니다. |

### 분석 Run 상태 전이

```mermaid
stateDiagram-v2
    direction TB
    state "대기 중" as Pending
    state "분석 중" as Processing
    state "완료" as Completed
    state "실패" as Failed
    state "취소" as Cancelled
    [*] --> Pending : 새 분석 접수
    Pending --> Processing : 워커가 분석 시작
    Pending --> Cancelled : 새 분석으로 대체
    Processing --> Cancelled : 새 분석으로 대체
    Processing --> Completed : 판단 결과 저장
    Processing --> Failed : 실행 오류 저장
    Processing --> Pending : 서버 기동 시 복구
```

[편집 가능한 분석 Run 상태 전이도](ORCHESTRATOR_RUN_STATE_TRANSITIONS.drawio)

| 이전 상태 | 계기 | 다음 상태 |
| --- | --- | --- |
| 새 Run | 분석 또는 재실행 접수 | `PENDING` · 대기 중 |
| `PENDING` | 워커가 DB에서 실행 선점 | `PROCESSING` · 분석 중 |
| `PROCESSING` | 판단 결과와 후속 조치 저장 성공 | `COMPLETED` · 분석 완료 |
| `PROCESSING` | 실행 오류 저장 | `FAILED` · 분석 실패 |
| `PENDING`, `PROCESSING` | 같은 사건에서 새 Run이 이전 Run을 대체 | `CANCELLED` · 분석 취소 |
| `PROCESSING` | 서버 기동 시 중단된 실행 복구 | `PENDING` · 같은 Run을 처음부터 실행 |

재실행 요청이 접수되면 새 ID의 Run이 `PENDING`으로 시작합니다. 복구는 기존 ID를 사용합니다. [Run 상태 SQL](../../src/main/resources/mybatis/mapper/orchestrator/OrchestratorRunDao.xml)

### 분석이 실패했을 때 기록되는 상태

실행 오류가 발생하면 워커는 오류를 분류하고, 실행 중이던 단계와 오케스트레이터 단계에 `FAILED`를 기록해 단계 스냅샷을 구성합니다. DB에는 여전히 `PROCESSING`인 Run의 상태를 `FAILED`로 바꾸고 오류 코드와 종료 시각을 저장합니다. 이미 취소된 Run에는 이 갱신이 적용되지 않습니다.

실패 처리가 바꾸는 상태는 **분석 Run과 그 내부 단계**입니다. 예를 들어 사건이 `ANALYZING`일 때 분석 오류가 발생하면, 이 처리 경로에서는 사건 상태가 `ANALYZING`으로 유지되고 해당 Run은 `FAILED`가 됩니다. SSE 구독 화면은 최종 Run 상태와 화면에 노출할 오류 코드를 받습니다.

실패한 최신 Run의 오류 코드가 재실행을 허용하고 사건 상태 등 접수 조건을 충족하면, 사용자는 새 Run을 요청할 수 있습니다. 새 Run은 현재 사건 자료를 다시 읽고 검토를 시작합니다.

관련 구현: [OrchestratorRunWorker](../../src/main/java/com/teamrefund/gre/service/orchestrator/execution/OrchestratorRunWorker.java), [OrchestratorRunService](../../src/main/java/com/teamrefund/gre/service/orchestrator/run/OrchestratorRunService.java).

## 1. 사건의 변화에 따라 분석 시작하기

사건을 접수하거나 사용자의 답변이나 판매자 회신 등 새로운 정보가 들어오면 그 시점의 사건을 다시 검토합니다. 서버는 분석 요청을 먼저 기록하고, 실행 가능한 시점에 워커에 맡깁니다.

| 시작 경로 | 트리거 | 구현 |
| --- | --- | --- |
| 사건 등록 | `CASE_CREATED` | [CaseRegistrationService](../../src/main/java/com/teamrefund/gre/service/cases/CaseRegistrationService.java) |
| 추가 질문 답변 | `USER_INFO_UPDATED` | [CaseInteractionService](../../src/main/java/com/teamrefund/gre/service/cases/CaseInteractionService.java) |
| 동기화 또는 직접 선택한 판매자 회신 분석 | `EMAIL_RECEIVED` | [CaseReplySyncService](../../src/main/java/com/teamrefund/gre/service/cases/CaseReplySyncService.java), [CaseLifecycleService](../../src/main/java/com/teamrefund/gre/service/cases/CaseLifecycleService.java) |
| 실행 재요청 | 원래 Run의 트리거 유형 | [OrchestratorRunService](../../src/main/java/com/teamrefund/gre/service/orchestrator/run/OrchestratorRunService.java) |

1. 일반 등록은 `PENDING` Run을 저장하고 같은 사건의 이전 활성 Run과 미응답 질문을 취소합니다. 같은 트리거로 중복 삽입이 발생하면 호출 서비스가 처리합니다.
2. 트랜잭션 커밋 후 디스패처가 작업을 실행기에 제출합니다. 디스패처는 서버 시작 시 실행을 복구하고, 주기적으로 `PENDING` Run을 조회해 제출합니다.
3. 워커가 DB에서 `PENDING → PROCESSING`을 선점합니다. 프롬프트를 읽고 실행 시점의 사건 정보, 현재 요구사항, 사용자 답변, 증빙·이메일 식별자를 바탕으로 상태를 구성합니다.
4. 엔진이 판단과 필요한 도구 작업을 수행합니다. 워커는 단계 진행을 저장하고 SSE로 전달합니다. 성공하면 완료 서비스에 결과를 넘기고, 실행 오류는 실패 상태로 기록합니다. 종료 시 메모리의 실행 상태를 정리합니다.

구현: [OrchestratorRunService](../../src/main/java/com/teamrefund/gre/service/orchestrator/run/OrchestratorRunService.java), [OrchestratorDispatchService](../../src/main/java/com/teamrefund/gre/service/orchestrator/execution/OrchestratorDispatchService.java), [OrchestratorRunWorker](../../src/main/java/com/teamrefund/gre/service/orchestrator/execution/OrchestratorRunWorker.java), [OrchestratorContextService](../../src/main/java/com/teamrefund/gre/service/orchestrator/context/OrchestratorContextService.java).

### 대기 중인 분석을 워커에 맡기는 과정

1. Spring이 서비스 빈을 구성하고, 디스패처에 `applicationTaskExecutor`를 주입합니다. 디스패처는 `gre.orchestrator.enabled`가 `true`이거나 설정이 없을 때 활성화됩니다.
2. `ApplicationReadyEvent`에서 엔진 빈을 확인합니다. 엔진이 있으면 중단된 실행을 복구하고 제출을 시작합니다. `FAILED` Run의 재실행은 별도 요청으로 접수합니다.
3. Run 등록 트랜잭션이 커밋되면 `dispatchCommitted()`가 취소된 이전 Run의 상태를 발행하고, 준비된 디스패처가 새 Run을 제출합니다. 이 경로에서 제출이 누락되거나 거절되면 3초 고정 지연으로 실행되는 `dispatchPending()`이 DB에서 대기 Run을 최대 100개 조회합니다.
4. 디스패처는 `submittedRunIds`에 Run ID를 넣어 실행기 대기열에 있는 작업까지 중복 제출을 막습니다. 실행기 제출이 거절되면 ID를 제거해 다음 조회에서 재시도할 수 있게 합니다.
5. 실행기에 제출된 작업이 `worker.execute(runId)`를 호출합니다. DB의 `claimPending()`에서 정확히 한 행을 `PROCESSING`으로 바꾼 작업만 실행을 이어갑니다. 워커가 반환하면 제출 작업의 `finally`에서 ID를 제거합니다.

### HTTP 요청과 분석 실행을 분리한 이유

사건 등록과 사용자 답변처럼 분석을 시작하는 계기는 여러 가지입니다. 이때마다 한 번의 분석을 Run으로 등록하면, 같은 워커와 엔진이 Run ID를 받아 현재 사건 정보를 읽고 오케스트레이터 AI의 판단과 도구 실행을 순차적으로 처리할 수 있습니다. Run은 **분석 흐름을 재사용하고 진행 상태를 추적하는 단위**이고, Executor와 Worker는 **등록된 Run을 HTTP 요청 처리와 분리해 실행하는 구조**입니다.

| 코드에서 확인한 경계 | 실제 동작 |
| --- | --- |
| HTTP 요청 접수 | 사건 등록 컨트롤러는 등록 서비스가 반환한 사건 ID와 Run ID를 담아 HTTP `202 Accepted`를 반환합니다. AI 결과가 준비될 때까지 기다리는 로직 없이 등록 결과를 응답합니다. [CaseController](../../src/main/java/com/teamrefund/gre/controller/cases/CaseController.java) |
| DB 커밋 후 작업 제출 | Run 등록 서비스는 `PENDING` Run을 저장하고 이벤트를 발행합니다. 디스패처의 `@TransactionalEventListener`는 기본 설정에 따라 커밋 후 `executor.execute(...)`로 작업을 제출합니다. [OrchestratorRunService](../../src/main/java/com/teamrefund/gre/service/orchestrator/run/OrchestratorRunService.java), [OrchestratorDispatchService](../../src/main/java/com/teamrefund/gre/service/orchestrator/execution/OrchestratorDispatchService.java), [Spring 트랜잭션 이벤트](https://docs.spring.io/spring-framework/reference/data-access/transaction/event.html) |
| 워커 실행 및 결과 저장 | 제출된 작업은 Run ID로 워커를 호출합니다. 대기 상태를 진행 중으로 전환하는 데 성공한 워커가 엔진으로 분석을 실행하고 완료 서비스에 결과를 넘깁니다. 완료 서비스는 별도 트랜잭션에서 결과를 반영합니다. [OrchestratorRunWorker](../../src/main/java/com/teamrefund/gre/service/orchestrator/execution/OrchestratorRunWorker.java), [OrchestratorCompletionService](../../src/main/java/com/teamrefund/gre/service/orchestrator/run/OrchestratorCompletionService.java) |

분석 시작과 접수 응답의 도착 순서는 실행 시점에 따라 달라질 수 있습니다. 애플리케이션이 보장하는 흐름은 **Run 등록 커밋 후 작업을 제출하고, HTTP 요청은 분석 완료를 기다리지 않는 것**입니다. 실행기 제출이 누락되거나 거절되면 주기적으로 DB에서 대기 Run을 다시 찾아 제출합니다.

## 2. 사건 상태를 읽고 다음 행동 판단하기

현재 요구사항과 사용자 답변, 증빙 목록, 판매자 회신 상태를 바탕으로 사건의 진행도를 파악합니다. 자료만으로 판단하기 어려우면 사건 기록, 사진, 판매처 정책을 추가로 검토합니다. 검토 결과가 생길 때마다 판단에 반영해 다음 단계로 넘어갈 조건이 갖춰졌는지 확인합니다.

### 분석에서 사용하는 상태 객체

워커는 분석을 시작할 때 DB에서 사건 정보를 읽어 `CaseContext`를 만들고, 이를 해당 분석의 `OrchestratorState`에 담습니다. `CaseContext`는 **분석을 시작할 때 알고 있던 사건 정보**, `OrchestratorState`는 **이번 분석에서 지금까지 확인한 내용과 결과**를 담습니다. `CaseContext.caseStatus`는 사건의 업무 단계이고, 대기·진행·완료 같은 Run 실행 상태는 DB의 Run 행에서 관리합니다.

![사건 정보와 판단](ORCHESTRATOR_STATE_OBJECTS.svg)

![검토 결과와 이메일 초안](ORCHESTRATOR_STATE_RESULTS.svg)

그림은 현재 분석 경로에서 쓰는 주요 객체 관계를 보여줍니다. 필드의 의미는 아래 표에서 확인할 수 있습니다. [편집 가능한 상태 객체 클래스 다이어그램](ORCHESTRATOR_STATE_OBJECTS.drawio)

| 객체 | 주요 필드 | 담는 내용 |
| --- | --- | --- |
| `CaseContext` | `caseId`, `caseStatus`, `caseType` | 사건 식별자, 분석 시작 시점의 사건 상태와 유형 |
| `CaseContext` | `merchantName`, `purchaseSite`, `orderNumber`, `purchasedAt`, `paymentAmountKrw` | 판매처와 구매 정보 |
| `CaseContext` | `requestedResolution`, `verifiedFacts` | 사용자가 원하는 해결 내용과 답변에서 가져온 사실. 사실 항목에는 값, 출처 종류·ID와 확인 여부가 포함됩니다. |
| `CaseContext` | `evidenceIds`, `relatedMessageIds` | 사건에 연결된 증빙과 이메일 ID. 상세 자료는 관련 도구가 조회합니다. |
| `OrchestratorState` | `runId`, `triggerType`, `caseContext` | 분석 식별자와 시작 계기, 사건 정보 |
| `OrchestratorState` | `awaitingSellerReply`, `unanalyzedPhotoIds` | 엔진이 분석 시작 시 확인한 회신 대기 여부와 추가로 분석할 사진 ID |
| `OrchestratorState` | `steps`, `evidenceAnalysisResults`, `caseReviewResult`, `policyReviewResult` | 분석 중 갱신되는 단계와 사진·사건·정책 검토 결과 |
| `OrchestratorState` | `decision`, `missingInformation`, `emailDraftResult` | 최종 판단과 추가 질문, 초안을 생성한 경우 그 결과 |
| `OrchestratorState` | `reliefDocumentResult` | 피해구제 자료 결과를 담도록 정의된 필드. 현재 엔진 실행 경로에서는 값을 채우지 않습니다. |
| `OrchestratorDecision` | `nextAction`, `reason`, `supportingEvidenceIds`, `requiredInformation`, `draftPurpose` | 모델이 제안한 행동과 근거, 인용 증빙, 추가 질문, 이메일 초안 작성 목적 |

판단을 시작할 때는 현재 `OrchestratorState`를 모델 입력으로 구성합니다. 도구가 결과를 반환하면 실행 중인 객체에도 반영합니다. 예를 들어 사진 분석이 새로 성공하면 다시 검토할 수 있도록 기존 사건·정책 결과를 비웁니다. 진행 중에는 단계 스냅샷을 저장하고, 완료 시에는 단계·판단·검토 결과·추가 질문을 결과 스냅샷으로 구성합니다. 이메일 초안은 완료 처리에서 별도로 저장합니다. 화면은 진행 조회용 응답을 받습니다.

관련 구현: [OrchestratorState](../../src/main/java/com/teamrefund/gre/ai/orchestrator/OrchestratorState.java), [CaseContext](../../src/main/java/com/teamrefund/gre/ai/orchestrator/CaseContext.java), [OrchestratorDecision](../../src/main/java/com/teamrefund/gre/ai/orchestrator/OrchestratorDecision.java), [OrchestratorContextService](../../src/main/java/com/teamrefund/gre/service/orchestrator/context/OrchestratorContextService.java).

### 상태를 바탕으로 판단하는 과정

`DefaultOrchestratorEngine.execute()`는 사건·Run 범위를 확인하고 현재 판매자 회신 대기 여부와 분석이 필요한 사진 ID를 조회합니다. 모델에 사건 상태를 전달하고, 도구에는 서버가 확인한 로그인 ID, Run·사건 범위, 진행 콜백과 취소 확인을 제공합니다.

`OrchestratorDecisionAgent.decide()`는 Responses API 응답에서 도구 요청을 확인합니다. 한 응답에서 첫 도구 요청만 실행하며, 추가 요청에는 `ONE_TOOL_PER_ROUND`를 반환합니다. 모델 출력과 `call_id`별 도구 결과를 다음 요청의 입력에 누적합니다. 도구 요청이 없는 응답을 받으면 판단 JSON을 읽습니다.

루프 상한은 `OrchestratorDecisionAgent.MAX_RESPONSE_ROUNDS`가 정합니다. 마지막 반복이거나 새 도구 실행이 없는 반복이 연속 두 번이면 도구 없이 최종 판단을 요청합니다. 이 제한은 `decide()` 호출마다 적용됩니다. 실제 Run의 모델 호출 수는 도구 사용, 재판단 분기와 SDK 재시도 여부에 따라 달라집니다.

| 도구 | 실제 동작 |
| --- | --- |
| `review_case` | 사건의 이메일, 증빙 설명, 답변을 검토합니다. 엔진의 결과 콜백에서 사건 검토 결과를 상태에 반영하고 기존 정책 결과를 비웁니다. |
| `analyze_evidence_image` | 요청된 증빙 ID에서 실행 가능한 사진을 골라 분석합니다. 이번 Run에서 성공한 사진의 결과는 재사용하고, 새 사진 분석이 성공하면 사건·정책 검토 결과를 비웁니다. |
| `review_policy` | 성공한 사건 검토를 입력으로 정책을 검토합니다. 현재 상태에 정책 결과가 있으면 재사용합니다. 정책 검토 결과는 Run 완료 전에 별도 트랜잭션으로 저장될 수 있습니다. |

첫 판단이 `REVIEW_POLICY`면 엔진이 사건·정책 도구를 직접 호출하고, 갱신된 상태로 한 번 더 판단을 요청합니다. 두 번째 판단도 `REVIEW_POLICY`이면 최종 검증에서 오류로 처리합니다.

구현: [OrchestratorDecisionAgent](../../src/main/java/com/teamrefund/gre/ai/orchestrator/OrchestratorDecisionAgent.java), [DefaultOrchestratorEngine](../../src/main/java/com/teamrefund/gre/service/orchestrator/execution/DefaultOrchestratorEngine.java), [CaseReviewTools](../../src/main/java/com/teamrefund/gre/tool/review/CaseReviewTools.java), [ImageAnalysisTools](../../src/main/java/com/teamrefund/gre/tool/image/ImageAnalysisTools.java), [PolicyReviewTools](../../src/main/java/com/teamrefund/gre/tool/policy/PolicyReviewTools.java), [오케스트레이터 AI 프롬프트](../../src/main/resources/prompts/orchestrator.txt).

### 프롬프트의 판단 기준

프롬프트는 한 Run에서 사용자 목표와 현재 진행 상태를 파악하고, 검토 결과를 근거로 **다음 행동 하나**를 제안하도록 지시합니다. 서버는 이 지시문과 판단 객체의 출력 형식을 모델에 전달합니다. 모델이 도구를 요청하면 서버가 실행하고 결과를 입력에 붙여 다시 호출합니다.

| 판단할 내용 | 프롬프트 기준 |
| --- | --- |
| 어떤 자료를 근거로 삼을까 | 사용자 목표, 거래 정보, 이전 답변, 증빙, 이메일, 이번 Run의 도구 결과를 확인합니다. 당사자의 주장, 자료로 확인된 사실, 아직 확인할 수 없는 부분을 구분합니다. |
| 어떤 도구를 언제 쓸까 | 주문과 쟁점을 식별할 수 있으면 사건 검토를 요청하고, 성공한 결과를 바탕으로 정책을 검토합니다. 사진에서 확인할 사실이 다음 판단에 중요하면 사진 도구를 선택합니다. 기존 결과를 재사용하고 새 사진이 판단 근거를 바꾼 경우 관련 검토를 다시 합니다. |
| 사용자에게 무엇을 물을까 | 기존 자료와 도구로 확인하기 어렵고, 답이 적용 정책이나 다음 행동을 바꾸며, 사용자가 직접 확인하거나 제공할 수 있을 때 **가장 중요한 질문 하나**를 요청합니다. 정책을 찾지 못했다는 이유만으로 질문을 만들지 않습니다. |
| 판매자 회신에서 무엇을 읽을까 | 선택한 최신 회신의 새 본문을 중심으로 판단합니다. 판매자가 사진을 요청하면 요청 조건과 이미 발송한 자료를 대조합니다. 환불 제안이나 처리 예정, 실제 처리 안내, 결제수단 반영 확인을 구분합니다. |
| 어떤 형식으로 결과를 제안할까 | 다음 행동과 한국어 판단 근거를 구조화해 반환합니다. `REQUEST_USER_INFO`에서만 질문 하나를 담고, `DRAFT_EMAIL`에서만 초안 목적을 지정합니다. 서버는 실제 검토 결과와 최종 행동 조건을 다시 확인합니다. |

예를 들어 주문번호가 비어 있어도 주문 확인 메일로 대상 주문이 확인되면 바로 검토합니다. 판매자가 환불을 처리했다고 했지만 금액이나 범위를 밝히지 않았다면, 필요한 정보가 확보된 경우 처리 내역을 묻는 이메일 초안을 제안합니다.

관련 구현은 [오케스트레이터 AI 프롬프트](../../src/main/resources/prompts/orchestrator.txt)와 [모델 요청·응답 처리](../../src/main/java/com/teamrefund/gre/ai/orchestrator/OrchestratorDecisionAgent.java)에 있습니다.

## 3. 판단 결과를 검증하고 사건의 다음 단계 기록하기

서버는 오케스트레이터 AI가 제안한 행동이 실제 검토 결과와 맞는지, 검토 중 사건 상태가 달라졌는지 확인합니다. 그 결과에 따라 사용자에게 질문하거나, 이메일 초안을 승인 대기로 두거나, 판매자 회신 또는 환불 확인을 기다립니다.

서버는 모델의 행동, 판단 근거, 인용한 증빙 ID를 검증합니다. `DRAFT_EMAIL`은 실제 사건·정책 검토 결과와 유효한 작성 목적이 필요하고, `FINISH_RUN`에도 두 검토 결과가 필요합니다.

초안 작성 전에 최신 회신 대기 상태를 다시 확인합니다. 여전히 회신 대기 중이면 `FOLLOW_UP` 목적, 정책 검토 결과, 최신 발송 메일을 검토했다는 기록이 있어야 후속 초안을 생성할 수 있습니다. 조건이 충족되지 않으면 `WAIT_FOR_SELLER_REPLY`로 전환합니다. 처음에 회신 대기 중이었고 검토 도중 대기가 해소되면 후속 초안 판단을 `FINISH_RUN`으로 바꿉니다.

완료 서비스는 사건과 Run을 순서대로 잠그고, 사건과 Run이 여전히 결과를 받을 수 있는 상태인지 확인합니다.

### 판단 결과에 따른 사건 상태 갱신

| 최종 행동 | 다음 사건 상태 | 완료 시 확인·저장 |
| --- | --- | --- |
| `REQUEST_USER_INFO` | `NEED_USER_INFO` · 추가 정보 대기 | 질문 하나를 검증하고 저장합니다. |
| `DRAFT_EMAIL` | `WAITING_APPROVAL` · 초안 승인 대기 | 초안의 사건과 수신자를 확인하고 초안 및 그 ID를 저장합니다. |
| `WAIT_FOR_APPROVAL` | `WAITING_APPROVAL` · 초안 승인 대기 | 승인 대기 중인 초안이 있는지 확인합니다. |
| `REQUEST_REFUND_CONFIRMATION` | `WAITING_REFUND` · 환불 확인 대기 | 상태 전환 조건을 충족할 때 적용합니다. |
| `FINISH_RUN`, `WAIT_FOR_SELLER_REPLY`, `PREPARE_RELIEF_DOCUMENTS` | `IN_PROGRESS` · 사건 대응 중 | 상태 전환 조건을 충족할 때 적용합니다. |

일반 상태 전환은 사건이 `ANALYZING`이거나 재실행인 경우에 적용되며, `WAIT_FOR_APPROVAL`은 별도로 적용됩니다. Run은 단계, 결과, 추가 질문을 스냅샷으로 저장하고 `COMPLETED`가 됩니다. 이메일 초안을 저장한 뒤 사용자가 승인하고 발송하는 과정은 [이메일 초안 승인과 발송 흐름](../email/EMAIL_SEND_FLOW.md)에서 확인할 수 있습니다.

분석을 요청하는 계기와 분석 완료 후 사용자 행동으로 이어지는 주요 전이는 다음과 같습니다.

| 이전 사건 상태 | 계기 | 다음 사건 상태 |
| --- | --- | --- |
| 신규 사건 또는 분석을 요청할 수 있는 사건 | 사건 등록 또는 추가 질문 답변 | `ANALYZING` |
| `IN_PROGRESS`, 수동 분석의 경우 `WAITING_REFUND`도 포함 | 판매자 회신 분석을 새로 접수 | `ANALYZING` |
| `WAITING_APPROVAL` | 이메일 초안 승인 | `WAITING_SEND` |
| `WAITING_SEND` | 승인 취소 또는 승인된 초안 수정 | `WAITING_APPROVAL` |
| `WAITING_SEND`, `WAITING_APPROVAL` | 발송 성공을 반영 | `IN_PROGRESS` |
| `IN_PROGRESS`, `WAITING_REFUND` | 사용자가 실제 환불 완료 확인 | `RESOLVED` |
| `IN_PROGRESS`, `WAITING_REFUND` | 사용자가 미환불 확인, 확인 메일 초안 작성 | `WAITING_APPROVAL` |
| `RESOLVED` | 사용자가 사건 종료 | `CLOSED` |

관련 구현: [CaseLifecycleService](../../src/main/java/com/teamrefund/gre/service/cases/CaseLifecycleService.java), [EmailDraftTransactionService](../../src/main/java/com/teamrefund/gre/service/email/EmailDraftTransactionService.java).

구현: [OrchestratorValidationService](../../src/main/java/com/teamrefund/gre/service/orchestrator/execution/OrchestratorValidationService.java), [DefaultOrchestratorEngine](../../src/main/java/com/teamrefund/gre/service/orchestrator/execution/DefaultOrchestratorEngine.java), [OrchestratorCompletionService](../../src/main/java/com/teamrefund/gre/service/orchestrator/run/OrchestratorCompletionService.java).

### 사건 상태 이력과 Run 기록

사건 타임라인은 **사건에 무슨 일이 있었고 왜 다음 단계로 넘어갔는지** 보여줍니다. Run 기록은 **한 번의 분석에서 AI가 무엇을 검토했고 어떤 근거로 다음 행동을 제안했는지** 보여줍니다. 예를 들어 이메일 초안이 저장되면 타임라인에는 사건이 승인 대기로 넘어간 이유가 남고, 해당 Run에서는 판단과 검토 결과를 확인할 수 있습니다.

| 기록 | 저장하는 내용 | 확인하는 화면 |
| --- | --- | --- |
| 현재 사건 상태 | `cases.cases_status`에 현재 대응 단계를 저장합니다. | 사건 상세의 현재 상태 |
| 사건 상태 이력 | `case_status_histories`에 사건 ID, 기록 당시 상태, 설명, 기록 시각을 쌓습니다. | 사건 타임라인과 상세의 최근 변경 사항 |
| 개별 Run 기록 | `orchestrator_runs`에 실행 상태, 다음 행동, 결과 스냅샷 또는 오류 정보를 저장합니다. | 사건별 분석 실행 목록과 Run 상세의 판단 근거·검토 기록 |
| 송수신 메일 | 사건에 연결된 메일 스레드의 발신과 회신을 메시지별로 저장합니다. | 사건 타임라인에 상태 이력과 함께 표시되는 메일 기록 |

- **사건 등록과 후속 요청**에서는 등록 이력과 분석 요청을 기록합니다. 추가 답변으로 사건이 분석 중으로 바뀌거나 판매자 회신 분석이 접수될 때도 해당 경로에서 이력을 기록합니다.
- **AI 판단으로 사건 상태가 바뀌면** 완료 트랜잭션에서 사건 상태와 이력을 함께 저장합니다. 판단 근거가 있으면 이력 설명에 사용하고, 비어 있으면 서비스가 준비한 기본 설명을 사용합니다. 승인·발송·환불 확인 같은 사용자 행동도 해당 전이 경로에서 이력을 남깁니다.
- **상태가 같아도 행동을 기록하는 경우**가 있습니다. 예를 들어 사건이 분석 중이 아닌 상태에서 재실행이 접수되면, 당시 사건 상태와 함께 분석 재실행 요청을 이력에 남깁니다. 워커의 분석 실패 기록은 Run에 저장됩니다.

백엔드는 `GET /api/cases/{caseId}/histories`에서 소유권이 확인된 사건의 이력을 최신 기록부터 페이지 단위로 반환합니다. 프런트는 이력과 메일을 합쳐 시간순으로 타임라인을 구성합니다. 분석 기록은 `GET /api/cases/{caseId}/runs`와 `GET /api/orchestrator-runs/{runId}`로 조회합니다.

관련 구현은 [사건 상태 이력 SQL](../../src/main/resources/mybatis/mapper/cases/CaseStatusHistoryDao.xml), [사건 이력 조회](../../src/main/java/com/teamrefund/gre/controller/cases/CaseController.java), [완료 처리와 이력 저장](../../src/main/java/com/teamrefund/gre/service/orchestrator/run/OrchestratorCompletionService.java), [Run 결과 조회](../../src/main/java/com/teamrefund/gre/service/orchestrator/run/OrchestratorRunQueryService.java), [프런트 타임라인 구성](../../../gre-frontend/features/cases/caseTimelineEntries.js)에 있습니다.

## 4. 화면에서 분석 진행도를 확인하고 연결 정리하기

화면을 열면 서버에서 현재 분석 상태를 읽습니다. 분석이 진행 중이면 이후 변경 사항을 이어서 받고, 완료·실패·취소가 확인되면 마지막 상태를 화면에 반영하고 연결을 닫습니다. 연결이 끊기면 화면을 다시 조회해 진행 상태를 확인할 수 있습니다.

화면은 `run-updated`의 Run 상태를 [분석 Run 상태 전이](#분석-run-상태-전이)에 따라 반영합니다. `run-progress`는 분석 중 어느 작업을 하고 있는지 보여주는 메시지입니다. 최종 Run 상태를 받은 뒤 화면을 갱신해 [사건 상태 전이](#사건-상태-전이)의 결과를 확인합니다.

### 구독과 이벤트 전달

```mermaid
sequenceDiagram
    participant B as 사건 화면
    participant P as Next.js 프록시
    participant S as SSE 서비스
    participant R as Run 조회
    participant W as 워커 또는 디스패처
    B->>P: 분석 대기 또는 실행 중이면 EventSource 연결
    P->>S: 세션 쿠키와 함께 SSE 구독 요청
    S->>R: 조회 권한과 현재 Run 상태 확인
    R-->>S: 현재 상태
    Note over S: Run ID별 구독 등록
    S-->>P: run-updated · 첫 상태
    P-->>B: 첫 상태 반영
    loop Run이 진행 중인 동안
        W->>S: 진행 메시지 또는 상태 변경 발행
        opt 상태 변경 알림
            S->>R: 상태 다시 읽기
            R-->>S: 현재 상태
        end
        S-->>P: run-progress 또는 run-updated
        P-->>B: 작업 메시지 또는 상태 반영
    end
    W->>S: 완료·실패·취소 상태 발행
    S->>R: 최종 상태 읽기
    R-->>S: 종료 상태
    S-->>P: run-updated · 최종 상태
    P-->>B: 최종 상태 전달
    Note over S: 구독 제거 후 emitter 완료
    Note over B: EventSource 닫고 사건 화면 갱신
```

[편집 가능한 SSE 시퀀스 다이어그램](ORCHESTRATOR_SSE_SEQUENCE.drawio)

1. 화면의 `CaseRunEvents`는 초기 Run 상태가 `PENDING` 또는 `PROCESSING`일 때 `EventSource`를 엽니다. Next.js 프록시는 `JSESSIONID`와 요청 취소 신호를 백엔드에 전달하고 SSE 응답 본문을 스트리밍합니다.
2. 백엔드 `GET /api/orchestrator-runs/{runId}/events`는 로그인 사용자에게 조회 권한이 있는지 확인합니다. 이후 `SseEmitter(0L)`를 Run ID별 구독 집합에 등록하고 `run-updated`로 현재 스냅샷을 즉시 전송합니다. 재접속도 현재 스냅샷부터 시작합니다. 단일 상태 조회에는 `GET /api/orchestrator-runs/{runId}`를 사용합니다.
3. 워커는 실행 시작과 단계 저장 후 상태 갱신을 발행합니다. `run-updated`를 전송할 때 서버는 Run을 다시 조회합니다. `run-progress`는 진행 단계와 메시지를 전달합니다. 서버는 15초 고정 지연으로 `keepalive` 주석을 보냅니다.
4. 초기 전송 이후의 이벤트는 구독별 대기열에 넣고 별도 전송 실행기에서 순서대로 처리합니다. 전송 실행기는 스레드 4개와 작업 대기열 64개를 사용하며, 구독별 대기 이벤트 한도는 32개입니다.

### 연결 종료와 정리

| 종료 계기 | 처리 흐름 |
| --- | --- |
| Run 완료 또는 실패 | 워커가 메모리 실행 상태를 정리하고 상태를 발행합니다. SSE 서비스는 `COMPLETED` 또는 `FAILED` 스냅샷을 보낸 뒤 구독을 제거하고 emitter를 완료합니다. |
| 이전 Run 취소 | 새 Run 등록 트랜잭션이 커밋된 뒤 디스패처가 이전 Run 상태를 발행합니다. SSE 서비스는 `CANCELLED` 스냅샷을 보낸 뒤 emitter를 완료합니다. |
| 구독 직후 조회한 Run이 이미 종료됨 | 최초 `run-updated`가 종료 스냅샷이므로 첫 전송 직후 구독을 정리합니다. |
| 상태 조회 실패, 타임아웃 콜백, 대기열 초과, 전송 작업 제출 거절 | 서버가 연결을 닫고 구독을 제거합니다. 구독 대기열이 가득 차면 기존 대기 이벤트를 비우고 종료 작업을 넣습니다. |
| 전송 중 예외 또는 emitter 오류·완료 콜백 | 서버가 구독을 제거하고 대기열을 비웁니다. 같은 Run에 남은 구독이 없으면 Run ID 항목도 제거합니다. |
| 브라우저가 최종 상태 수신 또는 화면에서 이탈 | 최종 상태를 받으면 `EventSource.close()` 후 화면을 갱신합니다. 컴포넌트가 해제되거나 구독 조건이 바뀌어도 연결을 닫습니다. |

브라우저에서 연결 오류가 나면 연결 끊김 상태를 표시하고 즉시 화면을 갱신한 뒤 4초마다 갱신합니다. `EventSource`가 다시 열리면 연결 끊김 상태를 해제하고 주기 갱신을 정리합니다. SSE 연결 수명과 워커 실행 수명은 독립적입니다. 화면을 닫아도 Run은 계속 실행됩니다.

구현: [OrchestratorRunController](../../src/main/java/com/teamrefund/gre/controller/orchestrator/OrchestratorRunController.java), [OrchestratorEventService](../../src/main/java/com/teamrefund/gre/service/orchestrator/event/OrchestratorEventService.java), [Next.js SSE 프록시](../../../gre-frontend/app/api/orchestrator-runs/%5BrunId%5D/events/route.js), [CaseRunEvents](../../../gre-frontend/features/cases/components/CaseRunEvents.js).

## 5. 이전 분석을 중단하거나 다시 요청하기

새 분석이 시작되면 이전 분석의 결과가 최신 사건 상태를 덮어쓰지 않도록 실행 상태를 확인합니다. 재실행은 최신 사건 정보를 다시 읽어 별도의 분석으로 처리합니다.

- 취소 확인은 워커와 엔진의 진행 처리, 모델 요청 전후, 도구 실행 경계에서 수행합니다. 완료 저장에서도 현재 Run 상태를 확인합니다.
- `POST /api/orchestrator-runs/{runId}/retry`는 사건의 최신 Run을 기준으로 새 Run을 등록합니다. 대상은 `PENDING`, `PROCESSING`, `COMPLETED`, 또는 재시도 가능한 오류가 기록된 `FAILED`입니다. 종료된 사건이거나 정산되지 않은 이메일 발송 시도가 있으면 요청을 거부합니다. 동일한 재실행이 이미 최신 Run이면 그 Run을 반환합니다. 재실행은 시작 시점의 사건 데이터를 다시 읽습니다.

구현: [OrchestratorRunController](../../src/main/java/com/teamrefund/gre/controller/orchestrator/OrchestratorRunController.java), [OrchestratorEventService](../../src/main/java/com/teamrefund/gre/service/orchestrator/event/OrchestratorEventService.java), [OrchestratorRunService](../../src/main/java/com/teamrefund/gre/service/orchestrator/run/OrchestratorRunService.java), [OrchestratorFailure](../../src/main/java/com/teamrefund/gre/exception/OrchestratorFailure.java).

## 6. 동시에 요청이 들어올 때 상태를 일관되게 저장하기

사용자 답변이나 판매자 회신이 들어오는 동안 기존 분석이 끝날 수 있습니다. 사건과 분석 결과를 함께 바꾸는 작업은 같은 사건에서 순서를 맞추고, 저장 직전에 그 분석이 여전히 실행 중인지 확인합니다. AI 호출을 기다리는 시간과 DB에 결과를 저장하는 트랜잭션은 분리됩니다.

### 언제 어떤 행을 잠그는가

| 작업 | 잠금과 확인 순서 | 트랜잭션에서 저장하는 내용 |
| --- | --- | --- |
| 기존 사건의 추가 질문 답변, 회신 분석 또는 분석 재요청 | 호출 서비스가 사건 행을 먼저 잠그고 현재 상태를 확인합니다. 이후 새 Run을 추가하고 이전 활성 Run 행을 조건부로 갱신합니다. | 등록이 성공하면 새 Run과 이전 Run 취소를 함께 반영합니다. 트리거가 중복되어 삽입하지 못하면 이전 Run 취소까지 진행하지 않습니다. |
| 정책 검토 결과 저장 | 사건 행 → 해당 Run 행을 각각 `SELECT … FOR UPDATE`로 잠급니다. Run이 같은 사건에 속하고 `PROCESSING`인지 확인합니다. | 정책 검토 결과를 저장합니다. 이 저장은 Run 완료 처리와 별도의 트랜잭션입니다. |
| 분석 완료 처리 | 사건 행 → 해당 Run 행을 잠급니다. Run이 `PROCESSING`이고 사건이 종료 또는 해결 상태에 들어가지 않았는지 확인합니다. | 해당하는 추가 질문 또는 이메일 초안, 사건 상태와 변경 이력, 최종 Run 상태와 결과를 한 트랜잭션에서 반영합니다. |

예를 들어 새 요청이 먼저 사건을 잠그고 이전 Run의 취소를 커밋하면, 뒤이어 완료 처리를 시도한 워커는 `CANCELLED` 상태를 읽고 완료 결과를 저장하지 않습니다. 완료 처리가 먼저 커밋하면 이전 Run은 `COMPLETED`로 기록되고, 뒤이어 들어온 요청은 새 Run으로 처리됩니다.

관련 구현: [사건 잠금 SQL](../../src/main/resources/mybatis/mapper/cases/CaseDao.xml), [Run 잠금과 취소 SQL](../../src/main/resources/mybatis/mapper/orchestrator/OrchestratorRunDao.xml), [정책 결과 저장](../../src/main/java/com/teamrefund/gre/service/orchestrator/policy/OrchestratorPolicyPersistenceService.java), [완료 결과 저장](../../src/main/java/com/teamrefund/gre/service/orchestrator/run/OrchestratorCompletionService.java).

### 상태를 확인하며 갱신하는 방법

Run을 실행하거나 진행 상황을 저장할 때는 SQL에서 기대하는 현재 상태를 함께 검사합니다. 워커는 갱신된 행 수로 결과를 확인합니다.

| 갱신 | SQL이 요구하는 현재 상태 | 결과 |
| --- | --- | --- |
| 실행 선점 `claimPending()` | `PENDING` | 한 행을 `PROCESSING`으로 바꾼 워커만 분석을 시작합니다. |
| 진행 저장 `updateProgress()` | `PROCESSING` | 단계 스냅샷을 갱신합니다. 갱신이 실패하면 워커가 현재 상태를 다시 읽어 실행 중단과 저장 오류를 구분합니다. |
| 완료 저장 `markCompleted()` | `PROCESSING` | 다음 행동, 결과 스냅샷, 종료 시각을 저장하고 `COMPLETED`로 바꿉니다. 갱신이 한 행에 반영되지 않으면 완료 서비스가 예외를 내고 트랜잭션을 롤백합니다. |
| 실패 저장 `markFailed()` | `PROCESSING` | 오류 코드, 종료 시각과 가능한 경우 단계 스냅샷을 저장하고 `FAILED`로 바꿉니다. 이미 상태가 바뀐 Run은 갱신 결과가 0행입니다. DB 저장 오류는 메모리에 보관한 뒤 5초 고정 지연으로 다시 시도합니다. |
| 이전 Run 취소 `cancelOtherActiveRuns()` | 같은 사건의 다른 `PENDING` 또는 `PROCESSING` Run | 해당 Run을 `CANCELLED`로 바꿉니다. 등록 트랜잭션 커밋 후 취소 상태를 SSE로 알립니다. |

사건 상태는 판단 결과나 사용자 행동에 따라 별도로 바뀝니다. 이메일 승인·발송 처리에서는 현재 사건 상태가 예상한 단계이고 해당 초안이 사건의 최신 초안인지 SQL에서 함께 검사합니다. 사건 상태가 실제로 바뀐 경우 변경 이력을 남깁니다.

관련 구현: [Run 상태 SQL](../../src/main/resources/mybatis/mapper/orchestrator/OrchestratorRunDao.xml), [워커 진행·실패 처리](../../src/main/java/com/teamrefund/gre/service/orchestrator/execution/OrchestratorRunWorker.java), [이메일에 따른 사건 상태 변경](../../src/main/java/com/teamrefund/gre/service/email/EmailDraftTransactionService.java).

## 7. 예외가 발생하면 어디서 처리하는가

### 예외 처리 개요

| 구분 | 어떤 경우인가 | 처리 방향 |
| --- | --- | --- |
| 재시도 가능한 예외 | 일시적인 모델 요청 오류가 발생했거나, 실패한 분석의 오류 코드가 재실행 허용 목록에 있습니다. | 오류가 발생한 범위에 따라 같은 요청이나 도구 작업을 다시 시도하거나, 사용자 요청으로 새 분석을 시작합니다. 실패 기록의 DB 저장 오류는 저장 작업만 다시 시도합니다. |
| 일반 예외 | 도구에 잘못된 입력이 전달됐거나, 권한·사건 범위 검증을 통과하지 못했거나, 재시도 조건에 해당하지 않는 실행 오류가 발생했습니다. | 도구 오류는 모델에 검증 결과를 돌려줄 수 있습니다. 워커까지 전달된 실행 오류는 Run에 실패로 기록합니다. |
| 실행 취소 | 새 분석이 시작되어 이전 Run이 대체되는 등 기존 Run이 취소됐습니다. | 작업을 중단하고, 화면에 취소 상태를 알립니다. |

### 오류 분류와 재시도 판단 기준

| 오류 코드 | 분류 기준 | 코드에서 확인하는 사례 |
| --- | --- | --- |
| `AI_REQUEST_FAILED` | 모델 API 호출 중 발생한 통신·서비스 예외를 서버가 분류한 코드 | SDK 입출력 예외, HTTP `408`, `409`, `429`, `5xx` 서비스 예외 |
| `AI_RESPONSE_INVALID` | 모델 응답의 형식 또는 도구 호출 정보가 계약을 위반 | 응답 미완료, 출력 목록 누락, 판단 JSON 변환 실패, 도구 호출 ID 누락, 미등록 도구 요청, 최종 판단 단계에서 도구 요청 |
| `AI_RESPONSE_INVALID` | 모델이 제안한 행동이나 근거가 현재 사건과 맞지 않음 | 다음 행동이나 판단 근거 누락, 다른 사건 증빙 인용, 필수 사건·정책 검토 누락, 유효하지 않은 이메일 초안 작성 목적 |
| `AI_RESPONSE_INVALID` | 완료 저장 전에 확인한 후속 조치가 조건을 충족하지 못함 | 승인 대기 중인 초안 누락, 추가 정보 요청에 유효한 질문 하나가 없음, 생성된 초안의 사건 또는 수신자가 현재 사건과 불일치 |

입력 자체가 잘못된 경우에는 아래와 같이 처리합니다.

| 입력 오류 | 처리 |
| --- | --- |
| 모델이 도구에 넘긴 인수가 잘못된 JSON이거나 JSON 객체가 아님 | 모델에 `INVALID_REQUEST`와 필드·사유(`INVALID_JSON` 또는 `JSON_OBJECT_REQUIRED`)를 반환합니다. 남은 재시도 횟수는 0으로 표시합니다. |
| 서버가 구성한 상태에서 Run ID·사건 정보가 빠졌거나 다른 사건의 결과가 섞임 | 엔진 상태 검증에서 `IllegalArgumentException`이 발생하고 워커는 `ORCHESTRATOR_EXECUTION_FAILED`를 기록합니다. |
| 모델 API가 HTTP `400`으로 요청을 거절함 | 발표에서는 GPT 통신 오류로 묶어 설명할 수 있습니다. 오케스트레이터 호출에서 별도 코드가 부여되지 않으면 실제 Run에는 일반 실행 오류인 `ORCHESTRATOR_EXECUTION_FAILED`가 기록되며, 이 코드로는 실패한 Run을 재실행할 수 없습니다. |

오류를 분류한 뒤에는 요청, 도구 작업, Run 등 재시도 범위별로 아래 조건을 확인합니다.

| 판단하는 위치 | 허용 기준 | 일반 오류 또는 재시도 불가로 보는 경우 |
| --- | --- | --- |
| 모델 API 요청 | 같은 HTTP 요청을 자동으로 다시 보낼지는 SDK가 판단합니다. | SDK가 호출 오류를 서버에 전달하면 위 오류 코드 분류 기준을 적용합니다. |
| 현재 Run의 도구 작업 | 사건 검토, 정책 검토, 사진 분석 도구는 작업이 `AI_REQUEST_FAILED`로 실패하고 남은 횟수가 있을 때 다시 실행할 수 있게 합니다. 사진은 증빙 ID별로 횟수를 관리합니다. | 입력·권한 오류, `POLICY_REVIEW_FAILED` 등 다른 작업 실패, 시도 횟수 소진입니다. 사진 분석에 이미 성공한 증빙은 결과를 재사용합니다. |
| 실패한 Run 전체 | 저장된 오류 코드가 `AI_REQUEST_FAILED` 또는 `AI_RESPONSE_INVALID`이고, 사용자가 소유한 사건의 최신 Run이어야 합니다. | 허용 목록에 없는 오류 코드, `RESOLVED`·`CLOSED` 사건, 발송 시도가 `SENDING` 또는 `UNKNOWN`인 사건은 신규 재실행 대상에서 제외합니다. |
| 실패 기록 DB 저장 | 실패 상태를 쓰는 DB 작업이 예외를 던지면 해당 쓰기만 다시 시도합니다. | 이미 Run이 취소되거나 종료되어 조건부 갱신이 0행이면 해당 쓰기를 종료합니다. |

예를 들어 모델 응답이 잘못되어 Run에 `AI_RESPONSE_INVALID`가 저장되면 사용자가 새 분석을 요청할 수 있습니다. 같은 코드가 도구 작업에서 발생한 경우에는 그 도구를 현재 Run에서 반복 실행할 수 있도록 허용하는 기준에 해당하지 않습니다.

### 재시도 가능한 예외에서의 동작

| 오류가 발생한 범위 | 재시도 조건 | 다시 수행하는 작업 |
| --- | --- | --- |
| 오케스트레이터 모델 요청 | SDK가 일시적인 요청 오류로 판단하면 최대 2회 재시도합니다. 클라이언트의 요청 타임아웃 설정은 2분입니다. | 같은 모델 요청을 다시 보내고, 복구되면 현재 판단을 계속합니다. |
| 같은 Run 안에서 실행한 도구 | 도구가 일시적 실패로 분류하면 작업별로 최초 시도 포함 최대 3회까지 허용합니다. 모델에 돌려주는 도구 오류에는 안전한 오류 코드와 남은 횟수가 포함될 수 있습니다. | 모델이 다음 라운드에서 해당 도구 작업을 다시 요청할 수 있습니다. 횟수는 판단 라운드 한도와 별도로 계산합니다. |
| 실패한 분석 Run | 최신 Run의 오류 코드가 `AI_REQUEST_FAILED` 또는 `AI_RESPONSE_INVALID`이고 사건·발송 상태 조건을 충족하면 사용자의 재실행 요청을 접수합니다. | 새 Run이 현재 사건 자료를 읽고 검토를 시작합니다. 응답 또는 최종 행동 검증 오류로 실패한 Run도 `AI_RESPONSE_INVALID`라면 이 경로를 사용할 수 있습니다. |
| 실패 상태를 DB에 저장하는 중 오류 | 실패 기록을 메모리에 보관하고 5초 고정 지연으로 다시 저장합니다. | 아직 `PROCESSING`인 Run에 실패 결과를 기록합니다. AI 분석은 다시 실행하지 않습니다. |

### 일반 예외에서의 동작

| 상황 | 처리 방식 | 진행 상태에 미치는 영향 |
| --- | --- | --- |
| 도구 입력·권한 오류 또는 재시도할 수 없는 도구 실패 | 모델에 오류를 반환하는 경로에서는 안전한 오류 코드와 남은 재시도 횟수 0을 전달합니다. 도구 인수 검증 오류에는 잘못된 필드와 사유도 포함합니다. | 도구 오류 응답을 받은 모델은 다음 행동을 판단할 수 있습니다. Run 재실행 가능 여부는 Run에 저장된 최종 오류 코드로 판단합니다. |
| 워커까지 전달된 실행 오류 | 진행 중이던 단계와 오케스트레이터 단계에 실패를 기록하고, 아직 실행 중인 Run을 `FAILED`로 갱신합니다. | 사건의 업무 상태는 유지됩니다. 실패한 Run의 오류 코드가 허용 목록에 있으면 사용자가 다시 분석을 요청할 수 있습니다. |

**취소 처리**는 현재 실행을 중단하는 경로입니다. 새 요청으로 기존 Run이 대체되면 취소 예외를 워커까지 전달하고, 화면에는 DB에 저장된 `CANCELLED` 상태를 알립니다.

관련 구현: [모델 요청 설정](../../src/main/java/com/teamrefund/gre/ai/orchestrator/OrchestratorResponsesClient.java), [입력·응답·판단 검증](../../src/main/java/com/teamrefund/gre/service/orchestrator/execution/OrchestratorValidationService.java), [도구 오류 반환](../../src/main/java/com/teamrefund/gre/ai/orchestrator/OrchestratorDecisionAgent.java), [도구 실패 횟수](../../src/main/java/com/teamrefund/gre/ai/orchestrator/OrchestratorToolAttempts.java), [Run 오류 분류](../../src/main/java/com/teamrefund/gre/exception/OrchestratorFailure.java), [완료 결과 검증](../../src/main/java/com/teamrefund/gre/service/orchestrator/run/OrchestratorCompletionService.java), [워커 실패 처리](../../src/main/java/com/teamrefund/gre/service/orchestrator/execution/OrchestratorRunWorker.java).
