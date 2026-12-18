# GRE 백엔드 트러블슈팅

현재 브랜치 이력에서 Git 작성자가 김정현인 커밋을 기준으로 정리했다. 이메일 등록은 Gmail에서 조회한 스레드와 메시지를 사건에 연결하고 저장하는 흐름을 뜻한다.

## 지휘자

| 증상 | 원인과 수정 | 근거 |
| --- | --- | --- |
| 모델 판단이나 도구 응답이 잘못되면 실패 원인을 구분하기 어려웠다. | 모델 호출 전후의 검증과 도구 호출 검증을 모으고, 형식이나 판단 규칙을 위반한 응답을 `AI_RESPONSE_INVALID`로 분류했다. | [실행 검증 통합](https://github.com/team-refund/gre-backend/commit/fa8f365) |
| DB 연결이 끊긴 동안 실패 처리도 실패하면 Run이 `PROCESSING`에 남았다. | 실패 코드와 스냅샷을 메모리에 보관해 DB 갱신을 다시 시도한다. 프로세스가 종료되면 기동 복구에서 중단된 Run을 처음부터 실행한다. | [실패 상태 저장 재시도](https://github.com/team-refund/gre-backend/commit/b2bdb94) |
| 재실행 실패 후 기존 질문이 사라지거나 완료 후에도 승인 대기 초안을 보낼 수 없었다. | 재실행 중 사건 상태와 미응답 질문을 유지하고 새 Run이 성공할 때 질문을 교체한다. 승인 대기 판단은 최신 초안이 `DRAFT`인지 확인한다. | [사건·질문 상태 보존](https://github.com/team-refund/gre-backend/commit/2e1c9a2) |

## 사건 검토

| 증상 | 원인과 수정 | 근거 |
| --- | --- | --- |
| 사건 검토 결과를 다음 판단에서 일관되게 사용하기 어려웠다. | 사건 검토 도구가 이메일·증빙·사용자 답변을 검토하고, 확인한 출처와 불확실성을 구조화해 지휘자에게 전달하도록 연결했다. | [사건 검토 도구 연결](https://github.com/team-refund/gre-backend/commit/9f7e351) |
| 사용자에게 표시되는 사건 요약에 내부 식별자와 링크가 노출됐다. | 요약 본문에는 사건 설명과 판단 근거를 남기고, 자료 추적에 필요한 ID는 구조화된 필드에 유지했다. | [사건 요약 정리](https://github.com/team-refund/gre-backend/commit/102fdd4) |
| 사건 82에서 판매자가 결제 증빙을 요청했는데 기존 환불 요청 초안이 다시 만들어졌다. | 수신 메일이 저장돼 있었지만 Run 253은 판매자 회신이 없다고 판단했다. 선택한 회신의 새 본문과 이전 문의 인용문을 구분하고, 요청 항목별로 확보된 자료와 누락된 자료를 확인하도록 프롬프트를 수정했다. | [판매자 회신 판단](https://github.com/team-refund/gre-backend/commit/a539fd0) |

## SSE

| 증상 | 원인과 수정 | 근거 |
| --- | --- | --- |
| 브라우저 연결 종료나 SSE 전송 오류가 분석 실행에 영향을 줬다. | 전송 오류가 난 구독을 정리하고 구독별 비동기 큐에서 전송하도록 변경했다. | [전송 예외 격리](https://github.com/team-refund/gre-backend/commit/d2e0dce) · [비동기 전송](https://github.com/team-refund/gre-backend/commit/dbba855) |
| 실행 중이라는 상태만 보여 현재 작업을 알기 어려웠다. | `run-progress`로 판단·사진 분석 등 진행 문구를 전달하고, `run-updated`로 Run 상태를 전달한다. | [단계별 SSE 진행 메시지](https://github.com/team-refund/gre-backend/commit/c5d4d3d) |

## 이메일 등록

| 증상 | 원인과 수정 | 근거 |
| --- | --- | --- |
| Gmail에서 조회한 스레드를 기준으로 사건별 이메일 이력을 관리해야 했다. | Gmail 스레드를 사건 단위로 연결하고, 사건에 등록된 이메일의 목록과 상세 조회를 구현했다. | [사건 단위 스레드 연결](https://github.com/team-refund/gre-backend/commit/3e6da4a) · [이메일 목록·상세](https://github.com/team-refund/gre-backend/commit/577b180) |
| 자동 조회가 답신을 찾지 못하거나 이전에 접수한 메시지를 다시 분석해야 했다. | 자동 조회는 이미 접수한 회신을 건너뛴다. 사용자가 후보에서 선택하면 그 메시지를 사건에 저장하고, 같은 메시지로도 별도의 Run을 만들 수 있도록 했다. | [선택 답신 저장·분석](https://github.com/team-refund/gre-backend/commit/ddb2a16) |

## 검증 범위

관련 변경을 포함한 [안정화 PR #34](https://github.com/team-refund/gre-backend/pull/34)와 [main 병합 PR #35](https://github.com/team-refund/gre-backend/pull/35)는 포맷·빌드·테스트를 통과했다. 사건 82는 저장된 메일과 Run 기록으로 증상을 확인했다. 수정한 프롬프트로 해당 사건을 재실행한 결과와 실제 Gmail 종단 간 재검증 결과는 확인되지 않았다.

<!-- gre-commit-inventory -->

## 전체 커밋 목록

세 저장소의 로컬 브랜치·원격 추적 브랜치·태그에서 접근 가능한 이력 중 김정현 또는 동일 Git 작성자 이메일로 기록된 커밋을 모았다. 머지·문서·테스트·설정 커밋을 포함하고, 재작성으로 해시가 달라진 커밋은 각각 표시했다.

`main`과 `dev`는 각 원격 추적 브랜치에 포함됐다는 뜻이다. `branch`는 그 외 참조에 남아 있는 커밋이다. 원격에서 확인된 커밋에는 GitHub 링크를 붙였다.

### 백엔드 134개

| Date | Commit | Branch | Subject |
| --- | --- | --- | --- |
| 2026-12-09 | [`5859e4d`](https://github.com/team-refund/gre-backend/commit/5859e4da3ecfeadb39bb7f896d4fcab80ecccb32) | branch | docs(orchestrator): 실행 흐름과 상태 전이 문서 정리 |
| 2026-12-09 | [`07e5b0e`](https://github.com/team-refund/gre-backend/commit/07e5b0e629d6a255d2d5fb8d01037898cd0ee91f) | branch | chore(git): 최신 main을 아키텍처 문서 브랜치에 반영 |
| 2026-12-09 | [`78cdba3`](https://github.com/team-refund/gre-backend/commit/78cdba3792f1e18aa33c216a7bca147e57fa69e8) | branch | docs(load-test): remove duplicate report and charts |
| 2026-12-09 | [`5c68526`](https://github.com/team-refund/gre-backend/commit/5c6852649109fc4cd64b9833fe5804fb0103048b) | branch | docs(load-test): document multi-agent performance findings |
| 2026-12-09 | `66b1fda` | branch | test(load-test): expand database and worker monitoring |
| 2026-12-08 | [`ec43f07`](https://github.com/team-refund/gre-backend/commit/ec43f07a4fed0061d60c23030bc461a287e80946) | branch | feature/locust |
| 2026-12-08 | [`60edcfb`](https://github.com/team-refund/gre-backend/commit/60edcfb64c590359cc2a973c85f0759acd3476d2) | branch | feat(load-test): 부하 테스트 구성 유지 |
| 2026-12-07 | [`62ba43c`](https://github.com/team-refund/gre-backend/commit/62ba43cee68d40dc7c5b9a5f5961bac8f158f8b3) | branch | Merge remote-tracking branch 'origin/dev' into feature/architecture-docs |
| 2026-12-07 | [`d23ccb8`](https://github.com/team-refund/gre-backend/commit/d23ccb86c026d4e3bbe26bb1ef97b60c3ff66b7f) | main | Merge pull request #35 from team-refund/dev |
| 2026-12-07 | [`28298a3`](https://github.com/team-refund/gre-backend/commit/28298a3275f85ba636c17850288d67bf180ddcc0) | main | Merge pull request #34 from team-refund/feature/orchestrator-finalization |
| 2026-12-07 | [`a539fd0`](https://github.com/team-refund/gre-backend/commit/a539fd0b1670b0dbc46d3c8f9230244a51f16716) | main | fix(orchestrator): 판매자 회신의 추가 자료 요청을 우선합니다 |
| 2026-12-07 | [`dbba855`](https://github.com/team-refund/gre-backend/commit/dbba855e13a5fea2d2d0d988bef7700a1c10afe8) | main | fix(orchestrator): SSE 전송을 Run 실행과 분리합니다 |
| 2026-12-07 | [`b3af76f`](https://github.com/team-refund/gre-backend/commit/b3af76f0cecea0b0e72bad66dc09e119e146aa15) | main | fix(orchestrator): 사진 분석 선점과 Run 취소를 직렬화합니다 |
| 2026-12-07 | [`2e1c9a2`](https://github.com/team-refund/gre-backend/commit/2e1c9a2f8275cfb5ed8643e3e33a35793faa5062) | main | fix(orchestrator): 재시도 시 사건과 질문 상태를 보존합니다 |
| 2026-12-05 | [`4dce151`](https://github.com/team-refund/gre-backend/commit/4dce151504694d2a6abe12d22779fc0516a42291) | main | Merge pull request #32 from team-refund/feature/refund-workflow |
| 2026-12-05 | [`1fffae2`](https://github.com/team-refund/gre-backend/commit/1fffae24d37b9dd397391dc81a0cc7da9a745a12) | main | feat(orchestrator): 판매자 답신 지연 시 재문의 초안을 준비합니다 |
| 2026-12-05 | [`c5d4d3d`](https://github.com/team-refund/gre-backend/commit/c5d4d3d206f0323748b04c0c6b59471c3853a43a) | main | feat(orchestrator): 실행 단계별 SSE 진행 메시지를 추가합니다 |
| 2026-12-05 | [`ddb2a16`](https://github.com/team-refund/gre-backend/commit/ddb2a16210ab5ec1e617a7b750808a7a248b3474) | main | feat(cases): 환불 확인 메일 초안과 선택 답신 분석 지원 |
| 2026-12-05 | [`5588d27`](https://github.com/team-refund/gre-backend/commit/5588d27801ab2cc6d6ee9c238f0b8fc035fed8b2) | main | merge(backend): dev 병합 및 이메일 답장 스레드 보존 |
| 2026-12-05 | [`b2bdb94`](https://github.com/team-refund/gre-backend/commit/b2bdb94cfdce889a1af06a59c87c99598465dc15) | main | fix(orchestrator): 실행 실패 기록과 DB 저장 재시도 정리 |
| 2026-12-05 | [`fa8f365`](https://github.com/team-refund/gre-backend/commit/fa8f365daa8ec520315469b5548eacf7c0ae7bba) | main | refactor(orchestrator): 에이전트 예외와 실행 검증 통합 |
| 2026-12-05 | [`32afdba`](https://github.com/team-refund/gre-backend/commit/32afdba1180ee005de572b94aa117053d32b321a) | main | refactor(error): 공통 오류 응답 정의 단순화 |
| 2026-12-04 | [`d28b689`](https://github.com/team-refund/gre-backend/commit/d28b689d56285ef7d5b0914be7d549bbf0689272) | main | feat(orchestrator): 대기 및 실행 중인 분석 재시작 허용 |
| 2026-12-04 | [`d2e0dce`](https://github.com/team-refund/gre-backend/commit/d2e0dce60f37ebaf42bff4f5b1610ddc339a045a) | main | fix(orchestrator): SSE 오류가 분석 실행으로 전파되지 않도록 처리 |
| 2026-12-04 | [`102fdd4`](https://github.com/team-refund/gre-backend/commit/102fdd49eaf28bdd2de11f947518b122e5be036d) | main | fix(orchestrator): 사건 요약에서 내부 식별자와 링크 제거 |
| 2026-12-04 | `04a18ca` | branch | feat(load-test): GRE 부하 테스트 환경과 모니터링 구성 |
| 2026-12-04 | [`e87847a`](https://github.com/team-refund/gre-backend/commit/e87847a79b5d05a5123318fad1f070406fc60050) | main | fix(orchestrator): 환불 검토와 사용자 답변 반영 개선 |
| 2026-12-04 | [`4095e57`](https://github.com/team-refund/gre-backend/commit/4095e578935571e3c1c598badd3c43f4ec0336ac) | main | fix(email): 실패한 이메일 발송 재시도 지원 |
| 2026-12-04 | [`6692680`](https://github.com/team-refund/gre-backend/commit/6692680f4d28b6fa637a9a6e31663cba9a4fce59) | main | Merge pull request #28 from team-refund/feature/email-send-retry-concurrency |
| 2026-12-04 | [`e309e2b`](https://github.com/team-refund/gre-backend/commit/e309e2b6f8be6c1deadfda9b63c044227d2d1b76) | main | test(email): 발송 회귀 테스트 호출 인자 정리 |
| 2026-12-04 | [`2520001`](https://github.com/team-refund/gre-backend/commit/25200018ad00d6371a726186b775eaa4af0a5ef9) | main | Merge remote-tracking branch 'origin/feature/community-ui-and-validation' into HEAD |
| 2026-12-04 | [`f63a133`](https://github.com/team-refund/gre-backend/commit/f63a133b513105a7d23c38b8a05c20e73dfa485f) | main | Merge remote-tracking branch 'origin/dev' into HEAD |
| 2026-12-04 | `a1e49cc` | branch | fix(email): 발송과 분석 재실행 간 충돌 방지 |
| 2026-12-04 | [`eb683c1`](https://github.com/team-refund/gre-backend/commit/eb683c1f5ebcb725bf27d68044e9b64e655660fb) | main | fix(email): 발송과 분석 재실행 간 충돌 방지 |
| 2026-12-04 | [`01316e6`](https://github.com/team-refund/gre-backend/commit/01316e64a4be2a7ae3dcb871eb003c8d8aa6adbc) | main | Merge pull request #26 from team-refund/feature/orchestrator-tool-recovery |
| 2026-12-04 | [`be3ba1d`](https://github.com/team-refund/gre-backend/commit/be3ba1d93678f7d3af73886c0ed7f3583e95dbd6) | main | fix(orchestrator): 도구 실패 복구와 재시도 제한 |
| 2026-12-04 | [`6fcad2c`](https://github.com/team-refund/gre-backend/commit/6fcad2c210a0ad117854a5c14f0e8c747365271b) | main | chore(policy): 미사용 벡터 검색 Advisor 제거 |
| 2026-12-04 | [`1f1fd3d`](https://github.com/team-refund/gre-backend/commit/1f1fd3df1ae75a7e5947429ab0a824e3064979ed) | main | feat(orchestrator): 사건 요약과 판단 근거 제공 |
| 2026-12-04 | [`750bb24`](https://github.com/team-refund/gre-backend/commit/750bb24e33733a34efe86ed08a3adbe2e8dbf190) | main | feat(cases): 사건 삭제와 요청값 검증 추가 |
| 2026-12-03 | [`13cd9fa`](https://github.com/team-refund/gre-backend/commit/13cd9faa8c762cf9601ffacac30126fd90325ef3) | main | feat(orchestrator): 완료된 실행의 재실행 허용 |
| 2026-12-03 | [`c5f9e9f`](https://github.com/team-refund/gre-backend/commit/c5f9e9fe1c47238f25d6bf5e2bcbcad57bc19019) | branch | docs(architecture): 시스템과 지휘자 아키텍처 문서 추가 |
| 2026-12-03 | [`7c51df9`](https://github.com/team-refund/gre-backend/commit/7c51df9bdfddf5198941ef9ff968a0fb0bc764f3) | main | refactor(orchestrator): 도구 실행 컨텍스트 타입화 |
| 2026-12-02 | [`fb6c9ba`](https://github.com/team-refund/gre-backend/commit/fb6c9ba758113ae533b0ba1e56709dc664a1dfb5) | main | Merge pull request #21 from team-refund/feature/orchestrator-run-flow |
| 2026-12-02 | [`342b469`](https://github.com/team-refund/gre-backend/commit/342b4698ff0bdb44c09c53527da350cc91af5850) | main | fix(ci): 백엔드 컨텍스트 테스트 환경 설정 |
| 2026-12-02 | [`0ba1ace`](https://github.com/team-refund/gre-backend/commit/0ba1acebc6fa5461152623aea651d2cfde2a90b5) | main | chore(orchestrator): PR 범위에서 문서 변경 제외 |
| 2026-12-02 | [`cf38b2d`](https://github.com/team-refund/gre-backend/commit/cf38b2d8d234cb18d436b3aa4270885d63bcc414) | main | feat(orchestrator): 회신 분석과 환불 확인 흐름 연결 |
| 2026-12-02 | [`69b423a`](https://github.com/team-refund/gre-backend/commit/69b423a4d57b4e37de66c409ae67e2727408577a) | main | fix(email): 지휘자 사건 검토 결과 계약과 생성 도구 연결 |
| 2026-12-02 | [`780f4f2`](https://github.com/team-refund/gre-backend/commit/780f4f23e85bc8ff7f16fcf0f1926a86d79cef16) | main | feat(orchestrator): 실행 계층 정리와 증빙 및 추가 답변 흐름 개선 |
| 2026-12-02 | [`65ff570`](https://github.com/team-refund/gre-backend/commit/65ff5704f9c1025c29e087e6962c6e1f168dc0c1) | main | fix(evidence): 증빙 바이너리와 기존 첨부 및 응답 계약 연결 |
| 2026-12-02 | [`ea0b605`](https://github.com/team-refund/gre-backend/commit/ea0b605f32ee4d7343b8b05b15c46ea6005bbaf1) | main | fix(email-draft): 지휘자 사건 검토 계약과 초안 입력 정렬 |
| 2026-12-01 | [`43f8e31`](https://github.com/team-refund/gre-backend/commit/43f8e31119bfe209fda0c3b2779a78b06e2d317d) | main | feat(orchestrator): 복구 가능한 실패 Run 재실행 지원 |
| 2026-12-01 | [`340daf2`](https://github.com/team-refund/gre-backend/commit/340daf2958b1ca513a5c90cf32ff48bfa4b9ca3f) | main | feat(cases): Run 취소와 사건 이력·정책 조회 연결 |
| 2026-12-01 | [`9f7e351`](https://github.com/team-refund/gre-backend/commit/9f7e351479d7b1e47d746c6ea1e1c5b893c52b4c) | main | feat(orchestrator): Responses 기반 사건·정책 검토 흐름 연결 |
| 2026-11-30 | [`6ff7a21`](https://github.com/team-refund/gre-backend/commit/6ff7a2162130b43419311726c978c87de1ccc9a1) | main | docs(cases): explain case detail and analysis workflows |
| 2026-11-30 | [`d180212`](https://github.com/team-refund/gre-backend/commit/d180212f7bbef810083714092ecf64f96699c405) | main | feat(orchestrator): connect case analysis tools and SSE progress |
| 2026-11-30 | [`ee77cfa`](https://github.com/team-refund/gre-backend/commit/ee77cfade80230a9838fabaeb03762a18ed22a1d) | main | refactor(orchestrator): align agent contracts and service validation |
| 2026-11-30 | [`8db8339`](https://github.com/team-refund/gre-backend/commit/8db8339f98ea3028f1904a7d155df0574203ec26) | main | feat(orchestrator): add run execution and user information workflow |
| 2026-11-30 | [`f339f89`](https://github.com/team-refund/gre-backend/commit/f339f89e4c834790cf0c27fee230d4230956eb4f) | main | feat(analysis): add case review agent and scoped analysis tool |
| 2026-11-30 | [`f9948d3`](https://github.com/team-refund/gre-backend/commit/f9948d3004dbc5463162fa571e12622babd80bac) | main | Merge pull request #18 from team-refund/feature/agent-state-contracts |
| 2026-11-30 | [`c706f1b`](https://github.com/team-refund/gre-backend/commit/c706f1bc3baa75ab6e31416853b69d01da706bb0) | main | feat(ai): define orchestrator and sub-agent state contracts |
| 2026-11-30 | [`e00a7c4`](https://github.com/team-refund/gre-backend/commit/e00a7c49b7d89286ebb97d7958a97eab6c599865) | main | Merge pull request #17 from team-refund/feature/case-summary-ai |
| 2026-11-30 | [`1959644`](https://github.com/team-refund/gre-backend/commit/1959644ab0c082b5753fd85f00c1b495e7958864) | main | merge: 최신 dev 반영 및 사건 DAO 충돌 해결 |
| 2026-11-28 | [`b912a3c`](https://github.com/team-refund/gre-backend/commit/b912a3cc219c988398bd5ffc070bdd2947f6776f) | main | chore(gmail): CSRF 설정과 도구 패키지 정리 |
| 2026-11-26 | [`f3f546c`](https://github.com/team-refund/gre-backend/commit/f3f546c006126dd56b2dcf8d001864f7a016b762) | main | docs(service): 기존 서비스 메서드 설명 추가 |
| 2026-11-28 | [`8c33dd8`](https://github.com/team-refund/gre-backend/commit/8c33dd8e8716b9afbb694d4be5c6110fab35ac16) | main | refactor(email): 사건 이메일 조회와 매퍼 정리 |
| 2026-11-28 | [`dee9d21`](https://github.com/team-refund/gre-backend/commit/dee9d2186835cb59aa728a0fc588f8e39451a7cd) | main | feat(cases): 사건 등록과 상세 조회 및 요구사항 수정 연결 |
| 2026-11-28 | [`ed57463`](https://github.com/team-refund/gre-backend/commit/ed57463a2dcbf83f5e7d1f430e0a356d42b43aec) | main | feat(email): 이메일 초안 직접 수정 API 추가 |
| 2026-11-28 | `54a6419` | branch | feat(cases): 사건 등록과 상세 조회 및 요구사항 수정 연결 |
| 2026-11-28 | [`577b180`](https://github.com/team-refund/gre-backend/commit/577b1803e98b8e156b5e4e9fe4f986a68bd2dc39) | main | feat(email): 사건 이메일 목록과 상세 조회 연결 |
| 2026-11-28 | [`3e6da4a`](https://github.com/team-refund/gre-backend/commit/3e6da4a93cc00b53c263c65634b17ad5ba1b5101) | main | fix(email): Gmail 스레드 연결을 사건 단위로 관리 |
| 2026-11-28 | [`9b7577c`](https://github.com/team-refund/gre-backend/commit/9b7577c01c17fb28d65eb748b9434bb35af02165) | main | Merge pull request #16 from team-refund/feature/case-dao-updates |
| 2026-11-28 | [`c61eb26`](https://github.com/team-refund/gre-backend/commit/c61eb26e212afd1f23e7fd6b977b4e22c3a830d9) | main | refactor(cases): 상태 갱신과 질문·이력 조회 단순화 |
| 2026-11-28 | `6c45ac9` | branch | fix(email): Gmail 스레드 연결을 사건 단위로 관리 |
| 2026-11-28 | `563eb87` | branch | feat(cases): 사건 등록과 상세 조회 및 요구사항 수정 연결 |
| 2026-11-28 | `91d9f93` | branch | feat(cases): 사건 등록과 상세 조회 및 요구사항 수정 연결 |
| 2026-11-28 | [`89d1ef1`](https://github.com/team-refund/gre-backend/commit/89d1ef16ddada3ccc84e8ffd4d2e5c4f4f9286ad) | main | fix(email): 승인된 초안에만 Gmail 발송 허용 |
| 2026-11-26 | [`0811e70`](https://github.com/team-refund/gre-backend/commit/0811e70e450a8e20f3c3edb719b24bdd4fa050e1) | main | feat(email): 사건 초안 저장과 Gmail 발송 구현 |
| 2026-11-26 | [`5a0d3a9`](https://github.com/team-refund/gre-backend/commit/5a0d3a9878825207078ec3f4e915ce80ca3eea7b) | main | feat(gmail): 계정 재연결과 연결 해제 구현 |
| 2026-11-26 | [`eac71d3`](https://github.com/team-refund/gre-backend/commit/eac71d31a366d3344e390aba30f58d8bd8f38394) | main | fix(gmail): DAO 호출과 상태 컬럼을 최신 스키마에 맞춤 |
| 2026-11-26 | [`df25d4d`](https://github.com/team-refund/gre-backend/commit/df25d4dd763baf89cacbd1f0bc5f6caed5fd5e09) | main | feat(gmail): 메일 스레드 조회와 초안 생성 추가 |
| 2026-11-23 | [`ee360b5`](https://github.com/team-refund/gre-backend/commit/ee360b59c5cf30d0c581f29eb38cf775c3286daa) | main | test(gmail): 토큰 저장과 메일 조회 단위 테스트 추가 |
| 2026-11-28 | `505a71e` | branch | chore(gmail): CSRF 설정과 도구 패키지 정리 |
| 2026-11-26 | `57e49ca` | branch | docs(service): 기존 서비스 메서드 설명 추가 |
| 2026-11-26 | `6b8a56b` | branch | feat(email): 사건 초안 저장과 Gmail 발송 구현 |
| 2026-11-26 | `38360bf` | branch | feat(gmail): 계정 재연결과 연결 해제 구현 |
| 2026-11-26 | `4da6d5e` | branch | fix(gmail): DAO 호출과 상태 컬럼을 최신 스키마에 맞춤 |
| 2026-11-26 | `649f549` | branch | fix(security): 인증된 사용자의 API 접근 허용 |
| 2026-11-26 | `923a42a` | branch | feat(gmail): 메일 스레드 조회와 초안 생성 추가 |
| 2026-11-23 | `69cf8f6` | branch | test(gmail): 토큰 저장과 메일 조회 단위 테스트 추가 |
| 2026-11-28 | [`8b9761f`](https://github.com/team-refund/gre-backend/commit/8b9761fca505287075418ec29ce8a212bdab4986) | main | Merge pull request #14 from team-refund/feature/email-persistence-dev |
| 2026-11-28 | [`c98e4f4`](https://github.com/team-refund/gre-backend/commit/c98e4f437a8dc6e17296816a1dc7929587eb0bed) | main | refactor(auth): 사용자 DAO와 세션 인증 설정 정리 |
| 2026-11-28 | [`1cfc78a`](https://github.com/team-refund/gre-backend/commit/1cfc78a334384d6924708d3b0b3b5a6bc9486a18) | main | style(email): 이메일과 Gmail 매퍼 가독성 개선 |
| 2026-11-28 | [`a57afba`](https://github.com/team-refund/gre-backend/commit/a57afba907a20dd6b56a570363178871802fa930) | main | feat(user): 사용자 CRUD와 상태 조회 추가 |
| 2026-11-28 | [`a38b84a`](https://github.com/team-refund/gre-backend/commit/a38b84ac29a235487107783172c745cf33d3baf9) | main | feat(email): 이메일 영속성 변경사항 이관 |
| 2026-11-28 | [`f8ac26c`](https://github.com/team-refund/gre-backend/commit/f8ac26cf26368b2b4fc2e22ea0a2efae4b3340ff) | main | Merge pull request #13 from team-refund/feature/email-orchestrator-dao-entity |
| 2026-11-28 | [`d70d9a5`](https://github.com/team-refund/gre-backend/commit/d70d9a52e7419a0866cf34f3ae36c41f796de19b) | main | Merge pull request #12 from team-refund/feature/db-entities |
| 2026-11-26 | `d52cd7b` | branch | docs(service): 기존 서비스 메서드 설명 추가 |
| 2026-11-26 | `aff4b5d` | branch | feat(email): 사건 초안 저장과 Gmail 발송 구현 |
| 2026-11-26 | `da93812` | branch | feat(gmail): 계정 재연결과 연결 해제 구현 |
| 2026-11-26 | `9fd03ef` | branch | fix(gmail): DAO 호출과 상태 컬럼을 최신 스키마에 맞춤 |
| 2026-11-26 | `503aeca` | branch | fix(security): 인증된 사용자의 API 접근 허용 |
| 2026-11-26 | `b4a4ff7` | branch | feat(gmail): 메일 스레드 조회와 초안 생성 추가 |
| 2026-11-23 | `8024a19` | branch | test(gmail): 토큰 저장과 메일 조회 단위 테스트 추가 |
| 2026-11-26 | `f13d11a` | branch | fix(security): 인증된 사용자의 API 접근 허용 |
| 2026-11-26 | [`eeb0443`](https://github.com/team-refund/gre-backend/commit/eeb04439f8435b0b85b8c11380b6611e2c4de500) | main | Merge pull request #11 from team-refund/feature/api-controller-endpoints |
| 2026-11-26 | [`89c88ea`](https://github.com/team-refund/gre-backend/commit/89c88ea9187038a3f19ff39fc89f65d60d030030) | main | docs(security): 신규 컨트롤러 경로의 접근 제한 명시 |
| 2026-11-26 | [`176476d`](https://github.com/team-refund/gre-backend/commit/176476d1c31bf0b179870ba115f9d7e7526df8f5) | main | fix(email): 초안 대화 이력 페이지네이션 제거 |
| 2026-11-26 | [`17880f4`](https://github.com/team-refund/gre-backend/commit/17880f4d9bacd4917ead17c420d48324a44205c1) | main | feat(entity): DB 테이블 기반 MyBatis 엔티티 추가 |
| 2026-11-26 | [`0c15f6f`](https://github.com/team-refund/gre-backend/commit/0c15f6f43b56688c4ac5d7aef8dfeddccbf4a28f) | main | docs(api): 컨트롤러 엔드포인트 설명 추가 |
| 2026-11-26 | [`a359e37`](https://github.com/team-refund/gre-backend/commit/a359e37de68b4f13624cb62bb4a625d01d583843) | main | feat(api): REST API 컨트롤러 경로 정의 |
| 2026-11-26 | `3cf0255` | branch | feat(gmail): 메일 스레드 조회와 초안 생성 추가 |
| 2026-11-24 | [`dabd5d2`](https://github.com/team-refund/gre-backend/commit/dabd5d272a62f979452d28c7fe9d9ca9499c0056) | main | Merge dev into main |
| 2026-11-24 | [`a092f32`](https://github.com/team-refund/gre-backend/commit/a092f3293dd8f16e6f198ba571f4013a90b2e44f) | main | refactor(mybatis): 설정과 매퍼 리소스 경로 통합 |
| 2026-11-24 | [`2d469c3`](https://github.com/team-refund/gre-backend/commit/2d469c313e95e98850eb04d8ddd68bcfd9fcab42) | main | Merge pull request #9 from team-refund/feature/gmail-test-login |
| 2026-11-24 | [`c39a796`](https://github.com/team-refund/gre-backend/commit/c39a796faafc16d9e18f3df766884d48aa0062c9) | main | fix(auth): Gmail 테스트 로그인에 DB 비밀번호 해시 사용 |
| 2026-11-23 | `c9d37d6` | branch | Merge origin/dev into feature/gmail-integration |
| 2026-11-23 | [`cb9e013`](https://github.com/team-refund/gre-backend/commit/cb9e01340f44c2c27a6765c7eb142526373c1c46) | main | Merge pull request #8 from team-refund/dev |
| 2026-11-23 | [`7893c75`](https://github.com/team-refund/gre-backend/commit/7893c756eb6ace7edc309a5df016afd25ac7116e) | main | fix(auth): Basic Auth 인증을 세션에 저장 |
| 2026-11-23 | [`7585dec`](https://github.com/team-refund/gre-backend/commit/7585decbda2a74e7a6da12ac145fd3cc45db2f73) | main | feat(auth): 테스트 계정 DB 비밀번호 인증 추가 |
| 2026-11-23 | [`31a888f`](https://github.com/team-refund/gre-backend/commit/31a888f7b359e0d3d99b0d552f5e409bb861fb17) | main | test(auth): 테스트 세션 로그인 단위 테스트 추가 |
| 2026-11-23 | `1ab2b4a` | branch | test(gmail): 토큰 저장과 메일 조회 단위 테스트 추가 |
| 2026-11-23 | [`e09c429`](https://github.com/team-refund/gre-backend/commit/e09c42901d31b116fdaf59aa5469af1c850096b2) | main | Merge pull request #7 from team-refund/dev |
| 2026-11-23 | [`65bfed6`](https://github.com/team-refund/gre-backend/commit/65bfed69c541ad0a082dfe57c379eac21b1c2c3b) | main | Merge pull request #5 from team-refund/feature/backend-dto-conventions |
| 2026-11-23 | [`c295a69`](https://github.com/team-refund/gre-backend/commit/c295a6952b5f9ad7631fe71f48588b7aeee14e45) | main | feat(auth): 테스트 사용자 세션 로그인 추가 |
| 2026-11-23 | [`cdba09c`](https://github.com/team-refund/gre-backend/commit/cdba09c3fac98b61367692e0af9c1f7bcabcf1b6) | main | feat(gmail): OAuth 연결 및 메일 조회 API 추가 |
| 2026-11-23 | [`d9114a3`](https://github.com/team-refund/gre-backend/commit/d9114a367f125b399712aae38d16b8f9a3c3472e) | main | docs(conventions): 백엔드 엔티티와 조회 DTO 규칙 정리 |
| 2026-11-23 | [`4496727`](https://github.com/team-refund/gre-backend/commit/4496727c236617223664b06cb574dac05efaa0c6) | main | Merge pull request #4 from team-refund/dev |
| 2026-11-23 | [`dc8c637`](https://github.com/team-refund/gre-backend/commit/dc8c637a1a95ceda1e954ad2a18cdeeb8d7e642d) | main | Merge pull request #1 from team-refund/feature/backend-setup |
| 2026-11-23 | [`ed36615`](https://github.com/team-refund/gre-backend/commit/ed366157346c0ab49a31992c57eec8e3a9459d90) | main | Merge pull request #3 from team-refund/dev |
| 2026-11-23 | [`b8e873d`](https://github.com/team-refund/gre-backend/commit/b8e873ddea8f0d9597cd45a77ba06f9d2c783e7a) | main | Merge pull request #2 from team-refund/feature/env-config |
| 2026-11-23 | [`b7b0055`](https://github.com/team-refund/gre-backend/commit/b7b0055d198f4c2513e8f34027a1664004409eaa) | main | chore(config): 환경변수 로드 및 콘솔 로그 설정 |
| 2026-11-22 | [`9d91545`](https://github.com/team-refund/gre-backend/commit/9d91545c22e3ebe5195d9537d0849a3a01992891) | main | ci(backend): Java 포맷과 Gradle 빌드 검증 추가 |
| 2026-11-22 | [`9104193`](https://github.com/team-refund/gre-backend/commit/91041936492ea450a3e93a5ac82824c399633ed4) | main | chore(backend): 백엔드 초기 구조 정리 |
| 2026-11-22 | [`63d8407`](https://github.com/team-refund/gre-backend/commit/63d840729ca39b77fe465901888df62dc56bf653) | main | chore(backend): GRE 백엔드 초기 프로젝트 구성 |

### 프론트엔드 50개

| Date | Commit | Branch | Subject |
| --- | --- | --- | --- |
| 2026-12-07 | [`3495f03`](https://github.com/team-refund/gre-frontend/commit/3495f03bff1ce116c4059cc913383074f9c3c652) | main | Merge pull request #16 from team-refund/dev |
| 2026-12-05 | [`aaf7b27`](https://github.com/team-refund/gre-frontend/commit/aaf7b2731c9cbe17eedede883b006dad79fd0f65) | main | Merge pull request #12 from team-refund/feature/refund-workflow |
| 2026-12-05 | [`8ed18cc`](https://github.com/team-refund/gre-frontend/commit/8ed18cc39c87172bffabfec704226d87b413c478) | main | feat(cases): 사건 분석 진행 문구를 실시간으로 표시합니다 |
| 2026-12-05 | [`e5cb380`](https://github.com/team-refund/gre-frontend/commit/e5cb3804b4c858262babd6df90fedd4caed263a4) | main | feat(cases): 타임라인과 미환불 후속 대응 개선 |
| 2026-12-05 | [`0cc6236`](https://github.com/team-refund/gre-frontend/commit/0cc623621b4c1bf1be0036c80c94f9e70c803edd) | main | refactor(community): 폼 태그를 버튼 이벤트로 전환 |
| 2026-12-05 | [`85a64fa`](https://github.com/team-refund/gre-frontend/commit/85a64fa366804c13523e157bfd0a091dc6775824) | main | merge(frontend): 최신 dev 변경 통합 |
| 2026-12-04 | [`4ee79a6`](https://github.com/team-refund/gre-frontend/commit/4ee79a6a95bd5986f8759cba7cce4e68919181ee) | main | feat(cases): 분석 재시작과 사건 요약 표시 개선 |
| 2026-12-04 | [`6400276`](https://github.com/team-refund/gre-frontend/commit/6400276f0c2ff8b5d7094eb04bd5eeb055267e67) | main | feat(cases): AI 검토 단계 구성과 표시 이름 개선 |
| 2026-12-04 | `1a35ea1` | branch | fix(load-test): 테스트 로그인과 프록시 Origin 설정 지원 |
| 2026-12-04 | [`f8bab72`](https://github.com/team-refund/gre-frontend/commit/f8bab72662de744b0b7a746da3a8865578cf4f55) | main | feat(auth): 로컬 프로덕션 빌드의 테스트 로그인 지원 |
| 2026-12-04 | [`088ccd8`](https://github.com/team-refund/gre-frontend/commit/088ccd8e32951613a56e87e72c9b9929f0bb98be) | main | fix(email): 실패한 이메일 발송 재시도 제공 |
| 2026-12-04 | [`a91e4e0`](https://github.com/team-refund/gre-frontend/commit/a91e4e0d9286a8e3350bcaf7c83e4512cb88053a) | main | Merge pull request #7 from team-refund/feature/case-detail-review |
| 2026-12-04 | [`9b45dc4`](https://github.com/team-refund/gre-frontend/commit/9b45dc492ecdda99cbb2f81e7cbf0362c3a58b26) | main | merge(community): 커뮤니티 화면 개선 통합 |
| 2026-12-04 | [`b5a3ab4`](https://github.com/team-refund/gre-frontend/commit/b5a3ab4ca655ffc397ee343a32a9db62486de596) | main | Merge remote-tracking branch 'origin/feature/case-registration-ui' into feature/case-detail-review |
| 2026-12-04 | [`a82f99c`](https://github.com/team-refund/gre-frontend/commit/a82f99c5caac520062595c910e10e673cbf227a8) | main | style(layout): 메뉴 전환과 기본 글자 크기 개선 |
| 2026-12-04 | [`cc4044f`](https://github.com/team-refund/gre-frontend/commit/cc4044f962daf9937fb25db1c3d878b64be6270a) | main | fix(cases): 타임라인과 증빙 더보기 위치 정렬 |
| 2026-12-03 | [`06fae1f`](https://github.com/team-refund/gre-frontend/commit/06fae1ffb7e5f85c3cff01823f62224f8508aa3f) | main | feat(cases): 사건 상세와 AI 검토 화면 개선 |
| 2026-12-02 | [`57fed6d`](https://github.com/team-refund/gre-frontend/commit/57fed6d1324f51afeff74931068875074e4de7a9) | main | Merge pull request #4 from team-refund/feature/orchestrator-frontend-integration |
| 2026-12-02 | [`ab7e304`](https://github.com/team-refund/gre-frontend/commit/ab7e304f8912c026dca148ba55e899a33496f158) | main | feat(cases): 이메일 회신과 환불 확인 화면 연결 |
| 2026-12-02 | [`562f5c1`](https://github.com/team-refund/gre-frontend/commit/562f5c1f76b59368492121eb42d4582fbeaec25e) | main | fix(email): Gmail 연결 관리 경로를 마이페이지로 유지 |
| 2026-12-02 | [`abf5bdd`](https://github.com/team-refund/gre-frontend/commit/abf5bddccc2780bd588a279f6e0584a7b908de76) | main | feat(cases): 증빙 팝업과 텍스트 및 사진 답변 연동 |
| 2026-12-01 | [`a6eea00`](https://github.com/team-refund/gre-frontend/commit/a6eea001e2f7c991d1f7e5377a0e303dc7e396b6) | main | feat(frontend): 최신 지휘자 상태와 마이페이지 및 홈 연동 반영 |
| 2026-12-01 | [`bcd7616`](https://github.com/team-refund/gre-frontend/commit/bcd7616fd6c64d2025647116bc05370e09e7162b) | main | feat(orchestrator): SSE 진행 상태와 질문 답변 및 정책 조회 연동 |
| 2026-12-01 | [`556bd28`](https://github.com/team-refund/gre-frontend/commit/556bd28a82a892300e9b2180493fc568dfd259b0) | main | refactor(frontend): 등록과 메일 조회를 버튼 동작으로 변경 |
| 2026-12-01 | [`72e0c89`](https://github.com/team-refund/gre-frontend/commit/72e0c895d2d7a7530a264a21e748d50bd2c566ec) | main | fix(auth): 로그아웃과 세션 만료 시 로그인 화면으로 전환 |
| 2026-11-30 | [`0620083`](https://github.com/team-refund/gre-frontend/commit/0620083232e05b063e7aa9b84526c4e812ee98b3) | main | Merge pull request #2 from team-refund/feature/case-list-detail-integration |
| 2026-11-30 | [`e86b2e4`](https://github.com/team-refund/gre-frontend/commit/e86b2e4995440ddc7bd4b7019a30eb96fe9281d4) | main | feat(cases): 개별 증빙과 최신 실행 조회 연결 |
| 2026-11-28 | [`5c73b34`](https://github.com/team-refund/gre-frontend/commit/5c73b34b139e4fdec001cc80837f6af3e129a3d1) | main | feat(cases): 실제 사건 등록과 상세 활동 화면 연동 |
| 2026-11-28 | [`828a403`](https://github.com/team-refund/gre-frontend/commit/828a40324c7e7a7f9e4af620765d3c0052082b8b) | main | feat(cases): 사건 목록과 상세 조회 및 예외 처리 연동 |
| 2026-11-28 | [`dc12a11`](https://github.com/team-refund/gre-frontend/commit/dc12a11efd9b5bc08114dbed9380ea1a0dcb8dc0) | main | fix(gmail): 서버의 초안 승인 상태로 발송 버튼 표시 |
| 2026-11-28 | [`dc87b5b`](https://github.com/team-refund/gre-frontend/commit/dc87b5bbe31a83642151aff833b8d652bcf259e2) | main | fix(gmail): 이메일 오류 안내와 발송 결과 확인 흐름 정리 |
| 2026-11-26 | [`0a19833`](https://github.com/team-refund/gre-frontend/commit/0a198331a0bf98d3527eb9be93cd5429b99d1fe2) | main | feat(gmail): 연결 관리와 이메일 발송 화면 연동 |
| 2026-11-28 | [`b72aa97`](https://github.com/team-refund/gre-frontend/commit/b72aa9724770e9cb79b827c2360135a85101dc25) | main | Merge pull request #1 from team-refund/feature/frontend-error-handling |
| 2026-11-28 | [`b4f7f56`](https://github.com/team-refund/gre-frontend/commit/b4f7f5613fd7614f2072df4fe44df0ad6fc62d46) | main | feat(frontend): 공통 API 오류와 화면 예외 처리 추가 |
| 2026-11-26 | [`c8c0aff`](https://github.com/team-refund/gre-frontend/commit/c8c0aff4f4bae60e586f5d1c338898fe9fac787e) | main | feat(cases): 사건 등록에 판매자 이메일 추가 |
| 2026-11-26 | [`e7011b1`](https://github.com/team-refund/gre-frontend/commit/e7011b13144325416d2f16ad4bc621be55c10d3e) | main | fix(cases): 증빙 첨부를 이미지로 제한 |
| 2026-11-25 | [`318bb37`](https://github.com/team-refund/gre-frontend/commit/318bb370fe4f08f8a4bc0feed1bc9fc50b2aecde) | main | feat(community): 게시글 정보와 목록 필터 및 페이지 추가 |
| 2026-11-25 | [`fc4638f`](https://github.com/team-refund/gre-frontend/commit/fc4638f8dd2f2e8c59f0bd1eccb1de6bf6b3e5f0) | main | feat(community): 채택 답변과 질문 완료 상태 표시 |
| 2026-11-25 | [`641fe84`](https://github.com/team-refund/gre-frontend/commit/641fe8461d4c3d455c1a31d24f69c889513b33b5) | main | fix(cases): Gmail 가져오기 제거 및 사진 증빙 제한 |
| 2026-11-25 | [`d0ebcc9`](https://github.com/team-refund/gre-frontend/commit/d0ebcc973f675731032c229550a84cd19140c869) | main | fix(cases): 상세 이동 시 사건과 Run 답변 유지 |
| 2026-11-25 | [`fa17440`](https://github.com/team-refund/gre-frontend/commit/fa174403ec810390d9012cf1fd7ab220a6ef02b2) | main | feat(cases): 요구사항과 AI Run 후속 대화 추가 |
| 2026-11-25 | [`bcbd0a2`](https://github.com/team-refund/gre-frontend/commit/bcbd0a2ab7665ef00e6cfe5c2a22a15d9c6997b9) | main | fix(home): 추천 버튼 제거 및 사건 등록 이동 정리 |
| 2026-11-25 | [`cf124e2`](https://github.com/team-refund/gre-frontend/commit/cf124e211d7ce79a2871d889b05fe6ccb02de0de) | main | feat(frontend): Figma 2차 시안과 화면 이동 적용 |
| 2026-11-24 | [`28d9f5f`](https://github.com/team-refund/gre-frontend/commit/28d9f5f07321897a88c64c876efe8598697da021) | main | refactor(auth): 테스트 로그인 프록시의 변수와 상수 정리 |
| 2026-11-24 | [`548d8d9`](https://github.com/team-refund/gre-frontend/commit/548d8d977eb5796594c7c5c47720746d7174ae2c) | main | feat(routes): 사건 하위 페이지와 정적 상세 경로 추가 |
| 2026-11-24 | [`7775b60`](https://github.com/team-refund/gre-frontend/commit/7775b60a744a823ba12fcf114fa4151e62007d93) | main | feat(home): 환불 홈 화면 리디자인 |
| 2026-11-24 | [`f111269`](https://github.com/team-refund/gre-frontend/commit/f11126976d5db23898b5dece63a3a37d880ac750) | main | feat(frontend): 공통 메뉴와 마이페이지 테스트 로그인 구현 |
| 2026-11-24 | [`b0be96e`](https://github.com/team-refund/gre-frontend/commit/b0be96ecf59c35c4aecb2e07b3e4ffff194accb9) | main | chore(frontend): GRE 프론트엔드 루트 구조 구성 |
| 2026-11-23 | `7365891` | branch | build(frontend): Notion 기술 스택과 개발 도구 버전 맞춤 |
| 2026-11-23 | `6bbfec2` | branch | chore(frontend): GRE 프론트엔드 초기 구성 및 CI 추가 |

### 데이터베이스 17개

| Date | Commit | Branch | Subject |
| --- | --- | --- | --- |
| 2026-12-09 | `9ba19ed` | branch | docs(database): 기능별 GRE ERD와 발표용 이미지 추가 |
| 2026-12-01 | [`d7d8310`](https://github.com/team-refund/gre_database/commit/d7d8310a367970c22d820860695c2dea7c17d19d) | main | refactor(db): 사건별 Gmail 스레드와 원화 정수 금액 반영 |
| 2026-11-26 | [`336698c`](https://github.com/team-refund/gre_database/commit/336698c3bdeb3b4d155252b665b4d9213ec92084) | main | docs(db): ERD 기능별 배치 및 증빙 설명 정리 |
| 2026-11-26 | [`775cf33`](https://github.com/team-refund/gre_database/commit/775cf3307ba6810cf793f667a7066bd0ff30d9d0) | main | refactor(db): 상태 컬럼 이름 정리 및 초안 버전 관리 제거 |
| 2026-11-23 | [`d1ac304`](https://github.com/team-refund/gre_database/commit/d1ac30400c337d58f9af23b214c229f349ba1b4d) | main | Add policy RAG migration and configure database port binding |
| 2026-11-23 | [`afb204c`](https://github.com/team-refund/gre_database/commit/afb204ca351bfe12965c675aa1178b2d51d3543a) | main | Add PostgreSQL 18 Docker setup with pgvector |
| 2026-11-22 | [`aa15c95`](https://github.com/team-refund/gre_database/commit/aa15c95e3957598219d5c19cebe365add54e694b) | main | Move Gmail tokens to OAuth2 authorized clients |
| 2026-11-21 | [`6040732`](https://github.com/team-refund/gre_database/commit/60407329e90ad88cf6d57739a05a7a1b3f2255d6) | main | Document Gmail connection status codes |
| 2026-11-21 | [`c5a9ee9`](https://github.com/team-refund/gre_database/commit/c5a9ee9a138118e876fc02ab592132bd5bcc46a8) | main | Update email drafting ERD layout |
| 2026-11-21 | [`761eb7a`](https://github.com/team-refund/gre_database/commit/761eb7a3f76fa919d73a6e505c4e6d3f82bdd4cd) | main | Track email approval, dispatch, and drafting memory |
| 2026-11-21 | [`326c8a5`](https://github.com/team-refund/gre_database/commit/326c8a514371d71ef08831947b7c615e540550b6) | main | Add case interactions for orchestrator runs |
| 2026-11-21 | [`a964694`](https://github.com/team-refund/gre_database/commit/a9646947439c6cc0d6615b66282a9c637ef5da66) | main | Add orchestrator run tracking |
| 2026-11-21 | [`4a48282`](https://github.com/team-refund/gre_database/commit/4a48282a6769e1452f542cc3448ab42eb157e3c4) | main | Store Gmail messages and allow nullable refresh tokens |
| 2026-11-21 | [`38831c1`](https://github.com/team-refund/gre_database/commit/38831c1cd0062d035750e2d5fd4d2c87f0a0247c) | main | Add case Gmail thread associations |
| 2026-11-20 | [`03f1b13`](https://github.com/team-refund/gre_database/commit/03f1b138d4c32de85cddd1feaaac638740180963) | main | 이메일 관련 테이블 생성 |
| 2026-11-20 | [`fc84ae2`](https://github.com/team-refund/gre_database/commit/fc84ae2e02820844de528d9e12070234dec97a9a) | main | Remove version column from community_comments and email_drafts tables |
| 2026-11-20 | [`20bcc1c`](https://github.com/team-refund/gre_database/commit/20bcc1c74086ad428c333b8cf18ac21f934f5ff1) | main | Add GRE database schema and diagram |
