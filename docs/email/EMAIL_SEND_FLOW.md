# 이메일 초안 승인과 발송 흐름

분석 중 이메일 초안을 생성하는 단계는 [오케스트레이터 AI 실행 흐름](../orchestrator/ORCHESTRATOR_FLOW.md#3-판단-결과를-검증하고-사건의-다음-단계-기록하기)에 정리되어 있습니다.

오케스트레이터 AI가 메일이 필요하다고 판단하면 분석 결과로 초안을 저장합니다. 그다음 사용자가 내용을 확인해 승인하고, 승인된 초안의 발송을 요청합니다.

## 발송 로직

1. **초안을 준비합니다.** 분석 완료 서비스가 사건과 수신자가 일치하는지 확인한 뒤 초안을 저장합니다. 분석이 완료되면 사용자가 검토할 초안이 생깁니다.
2. **사용자가 내용과 첨부를 확인하고 승인합니다.** 승인이 완료되면 승인된 내용을 발송할 수 있습니다.
3. **사용자가 발송을 요청합니다.** 서버는 사건의 소유권, 초안 승인 여부, 진행 중인 분석 여부, Gmail 연결과 회신 대상 스레드를 확인합니다. 같은 초안의 발송이 이미 접수된 경우에는 기존 시도 정보를 반환합니다.
4. **발송을 선점한 요청이 Gmail을 호출합니다.** 기존 메일에 답장하는 경우 해당 사건과 Gmail 연결에 속한 스레드를 사용합니다.
5. **발송 결과를 반영합니다.** 성공하면 발신 메일이 사건 이력에 추가되고, 상태 전이 조건을 충족한 사건은 대응 중으로 넘어갑니다. 오류가 나면 확인된 발송 실패와 발송 여부를 확인할 수 없는 경우를 구분합니다.

관련 구현: [승인·발송 API](../../src/main/java/com/teamrefund/gre/controller/email/EmailDraftController.java), [발송 조율](../../src/main/java/com/teamrefund/gre/service/email/EmailDraftSendService.java), [Gmail 요청과 오류 분류](../../src/main/java/com/teamrefund/gre/service/gmail/GmailSendService.java).

## 발송 상태

| 발송 시도 | 화면에서 설명할 의미 | 이후 동작 |
| --- | --- | --- |
| `SENDING` | 요청을 선점했고 결과를 기다리는 중 | 중복 요청은 기존 시도를 조회합니다. 발송 API는 이 상태를 202로 반환합니다. |
| `SENT` | Gmail의 메시지 ID와 스레드 ID를 받아 성공을 기록함 | 사건에서 발신 이력을 확인할 수 있습니다. |
| `FAILED` | Gmail 인증이나 요청 거절 등 확인된 오류로 발송을 완료하지 못함 | 명시적 재발송 요청이 기존 실패 시도의 횟수와 일치하고 발송 검증을 통과해야 다시 선점할 수 있습니다. |
| `UNKNOWN` | 통신 장애나 응답 식별자 누락 등으로 실제 발송 여부를 확인하기 어려움 | 같은 요청을 다시 받아도 기존 시도를 반환합니다. 동시에 발송 결과가 확정되지 않은 경우 분석 재요청도 제한합니다. |

## DB 저장과 상태 전이

| 시점 | 잠금과 확인 | 저장 및 상태 변경 |
| --- | --- | --- |
| 분석 완료 | 완료 서비스가 사건 → Run 순서로 잠그고, Run이 아직 분석 중인지 확인 | `email_drafts`에 초안을 저장합니다. 첨부 증빙을 연결하고 Run 결과에 초안 ID를 기록합니다. 사건은 승인 대기, Run은 완료로 갱신됩니다. |
| 초안 승인 | 승인 처리에서 소유한 초안을 잠그고 편집 가능한 초안인지 확인 | 사용자가 확인한 수신자·제목·본문과 첨부를 저장하고 초안을 `FINALIZED`로 변경합니다. 최신 초안이고 사건이 `WAITING_APPROVAL`이면 `WAITING_SEND`로 갱신합니다. |
| 발송 선점 | 사건 → 초안 순서로 잠급니다. 승인 상태와 활성 Run을 다시 확인하고, 기존 시도가 있으면 그 상태를 검사합니다. | 최초 발송은 `email_send_attempts`에 요청 키와 메일의 Message-ID를 기록합니다. 실패한 발송을 재요청할 때는 기존 시도가 `FAILED`이고 요청의 시도 횟수가 DB 값과 일치할 때만 다시 `SENDING`으로 갱신합니다. |
| Gmail 호출 | 발송 선점 트랜잭션을 먼저 커밋합니다. | 이미 저장한 발송 시도를 기준으로 외부 호출을 수행합니다. |
| 발송 성공 | 별도 트랜잭션에서 사건을 잠그고, 발송 시도가 여전히 `SENDING`인지 확인 | 발송 시도와 초안을 `SENT`로 갱신하고 Gmail 메시지·스레드 ID를 저장합니다. `case_email_threads`와 `email_messages`에 발신 이력을 남깁니다. 최신 초안의 사건이 발송 대기 상태이면 `IN_PROGRESS`로 갱신하고 상태 이력을 남깁니다. 이전 승인 경로를 위해 `WAITING_APPROVAL`에서도 전이를 시도합니다. |
| 발송 오류 | 발송 시도가 여전히 `SENDING`인 경우에만 결과 갱신 | 오류 코드를 저장하고 결과에 따라 `FAILED` 또는 `UNKNOWN`으로 변경합니다. |

`email_draft_attachments`는 초안과 첨부 증빙을 연결합니다. 승인 및 발송 성공 후 사건을 전이할 때는 SQL에서 **예상한 이전 사건 상태**와 **현재 최신 초안인지**를 함께 확인합니다.

관련 구현: [이메일 저장 트랜잭션](../../src/main/java/com/teamrefund/gre/service/email/EmailDraftTransactionService.java), [초안 및 발송 시도 SQL](../../src/main/resources/mybatis/mapper/email/EmailDraftDao.xml), [재발송 선점 SQL](../../src/main/resources/mybatis/mapper/email/EmailSendAttemptDao.xml), [사건 메일 이력 SQL](../../src/main/resources/mybatis/mapper/gmail/CaseEmailDao.xml), [사건 상태 전이 SQL](../../src/main/resources/mybatis/mapper/cases/CaseDao.xml).
