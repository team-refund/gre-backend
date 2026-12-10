# GRE 정책 검토 에이전트 실행 흐름

정책 검토 에이전트는 완료된 사건 검토를 입력으로 받아 eBay 공식 정책을 검색하고, 조항마다 현재 사건에 적용할 수 있는지 판단합니다. 오케스트레이터는 이 결과를 바탕으로 추가 정보가 필요한지, 판매자에게 보낼 이메일을 작성할지 다시 판단합니다. [오케스트레이터 전체 흐름](../orchestrator/ORCHESTRATOR_FLOW.md)

## 전체 실행 흐름

1. **검토를 요청합니다.** 오케스트레이터 판단이 `REVIEW_POLICY`이면 사건 검토를 먼저 확보한 뒤 `review_policy`를 호출합니다.
2. **지원 사이트인지 확인합니다.** 스토어 URL의 호스트가 지원 목록의 eBay 도메인 또는 그 하위 도메인에 해당하면 정책 검색을 시작합니다.
3. **정책을 검색하고 적용 여부를 판단합니다.** 정책 검토 모델이 사건의 주요 쟁점으로 벡터 검색을 호출하고, 검색된 조항마다 적용 여부와 사유를 작성합니다.
4. **검증된 결과를 저장하고 다음 행동을 판단합니다.** 현재 Run의 결과로 정책 근거를 전달하고 필요하면 이메일 초안에 활용합니다. [이메일 초안 작성 흐름](../email/EMAIL_DRAFT_FLOW.md)

## 코드 실행 흐름

**검토 진입과 지원 사이트 확인**

```mermaid
flowchart LR
    A["Engine → reviewCase()"] --> B["PolicyReviewTools.reviewPolicy()"] --> C["OrchestratorPolicyService.review()"]
    B -->|기존 결과 있음| R["결과 재사용"]
    C -->|지원 외 사이트| N["NOT_ASSESSED"]
```

**검색과 조항 판정**

```mermaid
flowchart LR
    A["PolicyReviewAgent.reviewPolicy()"] --> B["PolicySearchTool.searchPolicy()"] --> C["청크 ID 복원·판정 검증"]
    B -->|0건| N["POLICY_NOT_FOUND"]
    B -->|검색 실패| F["검토 실패"]
    C -->|검증 실패| F
```

**결과 저장과 재판단**

```mermaid
flowchart LR
    A["OrchestratorPolicyPersistenceService.save()"] --> B["사건·Run 확인 후 정책 결과 저장"] --> C["Run 상태 반영 및 다음 행동 재판단"]
    B -->|취소 또는 상태 오류| F["저장 중단"]
```

## 1. 사건 검토 결과로 정책 검색 준비하기

`PolicyReviewTools.reviewPolicy()`는 서버가 제공한 현재 Run 상태를 사용합니다. 완료된 사건 검토를 요구하며, 같은 사건 검토에 대한 정책 결과가 Run 상태에 있으면 재사용합니다. 새 사건 검토 결과가 반영되면 이전 정책 결과가 초기화됩니다.

`OrchestratorPolicyService`는 사건·Run 문맥을 검증하고 구매 사이트를 확인합니다. 지원하지 않는 사이트는 `NOT_ASSESSED`로 반환하며 벡터 검색이나 정책 결과 행 저장을 수행하지 않습니다. 지원 사이트의 경우 사건 검토 결과를 JSON으로 직렬화해 [정책 검토 프롬프트](../../src/main/resources/prompts/policy-review.txt)와 함께 모델에 전달합니다.

관련 구현은 [정책 검토 도구](../../src/main/java/com/teamrefund/gre/tool/policy/PolicyReviewTools.java), [정책 검토 서비스](../../src/main/java/com/teamrefund/gre/service/orchestrator/policy/OrchestratorPolicyService.java)에 있습니다.

## 2. 정책 검색과 조항별 판정

1. 모델은 사건의 주요 정책 쟁점을 담은 검색어로 `PolicySearchTool.searchPolicy()`를 호출합니다. 실행당 한 번 검색하며, 벡터 저장소에서 `platform=EBAY`, 설정된 유사도 임계값과 `top-k`를 적용합니다.
2. 도구는 청크 ID로 중복을 제거하고 모델에는 `C1`, `C2` 같은 임시 ID와 원문·메타데이터를 전달합니다. 실제 청크와 검색 완료 여부는 서버가 실행별로 기록합니다.
3. 검색이 정상 종료됐고 후보가 0건이면 서버가 `POLICY_NOT_FOUND`를 반환합니다. 후보가 있으면 모델 응답을 읽어 임시 ID를 실제 청크 ID로 복원합니다.
4. 검색된 청크와 판정 목록의 개수 및 ID 집합을 대조하고, 각 판정에 적용 여부와 사유가 있는지 검사합니다. 정책명·원문·공식 URL·유사도 점수는 검색된 청크에서 가져옵니다.

| 조항 판정 | 의미 |
| --- | --- |
| `APPLICABLE` | 확보된 사건 자료를 기준으로 조항을 적용할 수 있습니다. |
| `UNCERTAIN` | 추가 사실이나 증빙이 있어야 적용 여부를 판단할 수 있습니다. |
| `NOT_APPLICABLE` | 조항이 사건에 적용되지 않거나 관련성이 부족합니다. |

| 검토 상태 | 의미 |
| --- | --- |
| `EVIDENCE_SUFFICIENT` | 관련 정책과 적용을 판단할 근거를 확보했습니다. |
| `EVIDENCE_INSUFFICIENT` | 관련 정책은 찾았으나 적용 판단에 필요한 근거가 부족합니다. |
| `POLICY_NOT_FOUND` | 적용 근거로 활용할 공식 정책을 찾지 못했습니다. 정상 검색에서 후보가 0건인 경우도 포함합니다. |
| `NOT_ASSESSED` | 구매 사이트가 지원 범위 밖입니다. |
| `FAILED` | 검색·판정 검증·저장 과정에서 정책 검토를 완료하지 못했습니다. |

관련 구현은 [벡터 검색 도구](../../src/main/java/com/teamrefund/gre/tool/PolicySearchTool.java), [정책 검토 에이전트](../../src/main/java/com/teamrefund/gre/ai/PolicyReviewAgent.java), [RAG 실험 흐름](experiments/RAG_EXPERIMENT_FLOW.md)에 있습니다.

## 3. 결과 저장과 후속 활용

모델 호출을 마친 뒤 별도 트랜잭션에서 사건 → Run 순으로 잠급니다. Run이 같은 사건에 속하고 `PROCESSING`인지 확인한 다음 `policy_rag_results.review_result`에 검토 결과를 JSON으로 저장합니다. 취소된 Run의 저장 요청은 취소 예외로 처리합니다.

정책 검토 도구는 결과를 Run 상태에 반영하고 `POLICY_REVIEW` 단계의 진행 이벤트를 보냅니다. 완료된 Run이 참조하는 결과는 사건의 정책 검토 결과 조회에 사용됩니다. 최초 이메일 초안은 `APPLICABLE`과 `UNCERTAIN` 판정이 연결된 정책 원문과 판정 사유를 입력에 포함합니다. AI 초안 수정도 저장된 정책 결과를 참고합니다.

검색 도구 미호출, 검색 미완료, 잘못된 청크 ID나 필수 판정 값 누락은 실패로 처리합니다. 저장 전의 일시적 AI 요청 오류는 도구 재시도 판단에 반영되고, 저장이 시작된 뒤의 오류는 같은 도구 실행을 재개하지 않는 실패로 기록됩니다.

관련 구현은 [정책 결과 저장 서비스](../../src/main/java/com/teamrefund/gre/service/orchestrator/policy/OrchestratorPolicyPersistenceService.java), [정책 결과 매퍼](../../src/main/resources/mybatis/mapper/policy/PolicyRagResultDao.xml), [정책 결과를 사용하는 초안 생성 도구](../../src/main/java/com/teamrefund/gre/tool/email/EmailDraftGenerationTool.java)에 있습니다.
