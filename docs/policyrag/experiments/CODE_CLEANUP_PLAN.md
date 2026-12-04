# RAG·이메일 초안 코드 정리방안

## 정리 목적과 범위

이메일 초안 에이전트·생성 도구, RAG 에이전트·검색 도구·정책 검토 도구에서 미사용 코드, 중복 방어 처리, 활성 경로와 분리된 프롬프트를 정리한다. 실제 호출 경로를 기준으로 제거·통합할 부분과 유지할 검증을 구분한다.

서비스 동작의 결함과 기능 보완은 `IMPROVEMENT_PLAN.md`에서 관리한다. 이 문서는 기존 동작과 오류 계약을 보존하면서 코드를 단순화하고 진단 가능성을 높이는 작업을 다룬다.

발생 가능성은 소스 구조를 기준으로 판단했다. 운영 로그를 통한 발생 빈도 측정이나 오류 주입 테스트는 수행하지 않았다. 코드 변경 전에는 호출 위치와 입력 계약을 다시 확인한다.

**판단 수준**

- 도달하지 않는 분기 — 현재 라이브러리 계약 또는 호출 부재로 실행 경로가 확인되지 않는 경우
- 발생 가능성이 낮은 방어 — 서버가 직접 조립하는 입력에서만 발생할 수 있는 내부 계약 위반
- 유지 대상 — 외부 모델·검색·DB 응답, 중복 호출, 사용자 입력을 검증하는 처리

현재 호출 경로는 최초 생성의 `DefaultOrchestratorEngine → EmailDraftAgent.run → DraftGeneration → EmailDraftGenerationTool.generate`와 수정의 `EmailDraftController → EmailDraftRevisionService → EmailDraftAgent.reviseStream`이다. RAG는 `PolicyReviewTools → OrchestratorPolicyService → PolicyReviewAgent → PolicySearchTool`을 거친다.

## 1. 미사용 코드와 도달하지 않는 분기 정리

| 위치 | 현재 처리 | 판단 근거 | 권장 조치 |
| --- | --- | --- | --- |
| `EmailDraftAgent.reviseStream()` | 스트림 항목이 null이면 건너뜀 | Reactor 스트림은 null 항목을 허용하지 않아 정상 스트림에서 해당 콜백이 null을 받는 경로가 없다. | `chunk == null` 검사 제거 검토. 빈 문자열 검사는 유지 |
| `EmailDraftAgent.createEmailDraftRequest()` | state 또는 caseContext가 null이면 INVALID_REQUEST | 현재 소스에서 호출 위치가 없다. 엔진은 EmailDraftRequest를 직접 생성한다. | 호출 여부 재확인 후 미사용 메서드 전체 제거 검토 |

두 번째 항목은 현재 미사용으로 인해 실행되지 않는 코드다. 메서드 자체가 호출될 때 null 조건이 논리적으로 불가능하다는 의미는 아니다.

**변경 시 확인할 사항**

- `chunk == null`만 제거하고 빈 문자열은 그대로 처리한다. 스트림 오류는 onError 경로로 전달돼야 한다.
- 미사용 메서드를 제거하기 전 main·test 전체에서 직접 호출, 메서드 참조, 설정 기반 사용을 확인한다. 연관 import는 사용 여부에 따라 정리한다.
- 생성 요청을 직접 조립하는 기존 엔진의 사건 ID·실행 ID·첨부·정책 결과 전달 동작을 유지한다.

## 2. 중복 검증과 오류 변환 통합

| 위치 | 현재 처리 | 판단 근거 | 권장 조치 |
| --- | --- | --- | --- |
| `EmailDraftAgent.buildRevisionPrompt()` | JSON 직렬화 RuntimeException을 초안 생성 실패로 변환 | 서버가 만든 Map에 문자열·날짜·정수 등을 넣어 직렬화한다. 정상 입력에서 순환 참조나 직렬화 불가 객체가 들어갈 가능성이 낮다. | 오류 변환 단순화 검토. 모델 호출 오류와 내부 직렬화 오류의 진단 가능성 유지 |
| `EmailDraftAgent.reviseStream()` | draftContext·caseContext·executionContext·caseId null 검사 | 현재 서비스가 DB 조회 후 컨텍스트를 직접 생성한다. 정상 API 호출에서는 누락되기 어렵다. | 내부 계약 검증을 한곳에 둘지 검토. instructions 공백 검사는 유지 |
| `EmailDraftGenerationTool.validateRequest()` | 요청·사건 컨텍스트·실행 컨텍스트·caseId null 검사 | 운영 엔진이 상태 검증 후 요청을 조립한다. | 경계 검증은 유지하고 중복 여부만 정리 |

발생 가능성이 낮다는 이유만으로 일괄 제거하지 않는다. 내부 프로그래밍 오류의 진단과 향후 호출 경로 변경을 고려한다.

**통합 검토 기준** — Controller의 요청 검증은 사용자 입력을, Service의 조회·권한 검증은 사건 접근을, Agent·Tool 경계 검증은 내부 실행 계약을 담당한다. 같은 값의 동일 검증을 여러 계층에서 반복하는 경우 어느 호출자를 보호하는지 확인한다. 다른 진입점이 사용한다면 검증을 유지한다. 오류를 제거한 뒤 NullPointerException으로 바꾸는 방식의 단순화는 피한다.

직렬화 catch를 통합할 때는 Flux 구독 전 동기 실행과 구독 후 비동기 실행의 차이를 확인한다. buildRevisionPrompt의 예외는 Flux.defer 내부 오류와 처리 시점이 다르므로 catch 이동 후 기존 오류 응답이 유지되는지 검증해야 한다.

## 3. 정리 과정에서 보존할 검증과 중복 실행 방지

### RAG 에이전트·도구

| 처리 | 유지 근거 |
| --- | --- |
| 빈 검색어 거부 | 검색어는 모델이 생성하므로 빈 값이 나올 수 있다. |
| 검색 미호출·미완료 검사 | 프롬프트만으로 도구 실행과 성공을 보장할 수 없다. |
| 검토 결과 개수·청크 ID 일치 검사 | 모델이 청크를 누락하거나 잘못된 ID를 반환할 수 있다. |
| 빈 응답·JSON 변환 실패 처리 | 모델 응답과 외부 호출은 비정상 결과를 반환할 수 있다. |
| DB 저장 건수·생성 ID 확인 | 저장 실패와 Mapper 계약 오류를 감지한다. |
| 같은 실행의 정책 도구 재호출 시 기존 결과 반환 | 모델의 반복 호출로 인한 중복 저장을 방지한다. |

현재 검토에서는 RAG 영역에 제거를 권할 만큼 도달 불가능한 예외 분기를 확인하지 못했다. 검색을 한 번으로 제한하는 분기는 검색 전략에 관한 별도 개선 항목이다.

**검증 예시** — 검색 도구 미호출, 빈 검색어, 벡터 검색 예외, 응답 청크 누락, 잘못된 청크 ID, 저장 실패를 각각 주입한다. 모델·검색 실패가 정상 저장으로 이어지지 않고 실행 상태에 기록돼야 한다. 검색 결과 0건은 정상 업무 결과로 유지한다. 필수 판정값 검증 보완은 `IMPROVEMENT_PLAN.md`의 RAG 필수 판정값 항목에서 관리한다.

### 이메일 초안 에이전트·도구

| 처리 | 유지 근거 |
| --- | --- |
| 도구 호출 후 generation 결과 null 검사 | toolChoice가 required여도 정상 도구 실행과 결과 생성까지 보장하지 않는다. |
| 모델 응답의 제목·본문 공백 검사 | 형식이 맞아도 필수 내용이 비어 있을 수 있다. |
| 스트리밍 실패·JSON 변환 오류 처리 | 네트워크 중단과 모델 형식 오류가 발생할 수 있다. |
| SummaryExtractor의 잘못된 유니코드 처리 | 스트리밍 중 받은 모델 출력이 올바른 JSON 이스케이프라는 보장이 없다. 최종 JSON 변환 검증도 유지한다. |
| BusinessException 재전파 | 이미 분류한 업무 오류가 일반 생성 실패로 덮이는 것을 방지한다. |
| 생성 도구의 기존 결과 재사용 | 동일 생성 컨텍스트에서 반복 호출될 때 중복 모델 실행을 줄인다. |

**스트림 검증 예시** — 요약 문자열의 유니코드 이스케이프를 여러 조각으로 나눠 전달하고 최종 JSON 변환을 확인한다. 중간 연결 종료·빈 응답·제목 또는 본문 누락도 확인한다. 요약 일부가 화면에 표시됐더라도 최종 생성이 실패하면 완성된 수정안으로 저장·승인되지 않아야 한다.

## 4. 잔여 코드·프롬프트 정리와 오류 진단 보완

### 추가 확인 사항

| 대상 | 확인 결과와 조치 |
| --- | --- |
| `PolicySourceAdvisor` | 현재 소스에서 등록·사용 참조가 확인되지 않는다. 기존 Advisor 경로의 잔여 코드인지 확인 후 제거 검토 |
| `email-draft-generate.txt`, `email-draft-revise.txt` | 실행 코드는 동명의 `.md` 프롬프트를 로드한다. 전체 참조 확인 후 사용되지 않는 파일 정리. 프롬프트 변경은 실제 로드되는 `.md`에 반영 |
| `EmailDraftAgent.revise()` | `EmailDraftRevisionTest`에서 호출 중이다. 운영 호출이 없다는 이유로 제거하지 않는다. |

`PolicySourceAdvisor`는 컴포넌트 등록과 Bean 생성, ChatClient Advisor 연결 여부를 함께 확인한다. 선언 외 참조가 없다는 검색 결과는 제거 후보의 근거이며, 리플렉션·외부 설정 사용 여부는 변경 직전에 확인한다.

프롬프트 정리는 실제 ClassPathResource 경로, 테스트 로딩, 문서 참조를 대조해 수행한다. `.txt`와 `.md`의 내용 차이가 있으므로 사용하지 않는 파일의 지침을 활성 프롬프트에 무조건 합치지 않는다. 현재 실행 규칙과 의도한 기능을 먼저 확인한다.

### 오류 진단 보완

초안 생성의 직렬화·통신·응답 변환 실패가 같은 생성 실패 코드로 묶인다. NDJSON Controller도 스트림 오류를 안전한 메시지로 바꾼다. 사용자 오류 계약을 유지하면서 내부에는 실패 단계·원인·추적 정보를 기록해 진단할 수 있게 한다. 예상치 못한 오류가 응답 변환 과정에서 관찰되지 않는 상황을 방지한다. 로그와 오류 주입을 통한 검증은 아직 수행하지 않았다.

**기록할 정보** — 요청 또는 실행 식별자, 사건·초안 ID, 실패 단계, 예외 유형, 원인 연결, 재시도 가능 여부. 실패 단계는 입력 직렬화·모델 호출·응답 변환·결과 검증·DB 저장을 구분한다. 원문 이메일, 인증 정보, 모델 응답 전체를 오류 메시지나 로그에 무조건 포함하지 않는다.

**완료 기준** — 사용자에게 전달하는 안전한 오류 코드·메시지와 NDJSON error 이벤트 계약을 유지하면서, 동일한 생성 실패 메시지 뒤의 원인을 서버에서 추적할 수 있다. 동기 입력 오류와 스트림 중 오류를 각각 검증한다.

## 5. 실행 순서와 완료 기준

1. 미사용 `createEmailDraftRequest()`의 호출 여부를 확인하고 제거한다.
2. Reactor 항목의 null 검사를 정리한다.
3. 서버 생성 입력의 중복 검증과 직렬화 오류 변환을 검토한다.
4. 외부 모델 응답·검색·DB 결과의 검증을 유지한다.

변경 후 최초 초안 생성, AI 수정 스트리밍, 필수 입력 오류, 비정상 모델 응답의 오류 분류가 유지되는지 확인한다. 이번 검토에서는 구현 변경을 수행하지 않았다.

## 코드 위치

아래 경로는 `gre-backend` 저장소 기준이다.

- `src/main/java/com/teamrefund/gre/ai/EmailDraftAgent.java`
- `src/main/java/com/teamrefund/gre/tool/email/EmailDraftGenerationTool.java`
- `src/main/java/com/teamrefund/gre/service/email/EmailDraftRevisionService.java`
- `src/main/java/com/teamrefund/gre/service/orchestrator/execution/DefaultOrchestratorEngine.java`
- `src/main/java/com/teamrefund/gre/ai/PolicyReviewAgent.java`
- `src/main/java/com/teamrefund/gre/tool/PolicySearchTool.java`
- `src/main/java/com/teamrefund/gre/tool/policy/PolicyReviewTools.java`
