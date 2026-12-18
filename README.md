# GRE Backend

GRE는 해외 직구 환불·반품 문제를 해결하도록 돕는 AI 에이전트 서비스입니다. 구매자가 겪는 언어 장벽과 복잡한 판매처 정책을 고려해 사건의 대응 방향을 분석하고, 판매자와 이메일로 소통하는 과정을 지원합니다.

백엔드는 사건 관리, AI 분석, 증빙 검토, 판매처 정책 검색, Gmail 연동, 커뮤니티 기능을 제공하는 Spring Boot 애플리케이션입니다.

## 주요 기능

- **환불 사건 관리** — 사건 등록부터 증빙, 추가 질문, 대응 이력 및 결과 관리
- **AI 오케스트레이터** — 사건 상태에 따라 필요한 도구와 에이전트를 실행하고 분석 진행 상황 및 후속 행동 안내
- **정책 RAG** — 판매처 정책 문서를 검색해 환불·반품 검토의 근거 제공
- **증빙 검토** — 등록된 사진과 사건 정보를 분석해 대응에 필요한 정보 확인
- **Gmail 연동** — 이메일 초안 생성 및 수정, 사용자 승인 후 발송, 판매자 회신 확인 및 후속 분석
- **커뮤니티** — 환불·분쟁 경험 공유, 질문, 게시글 작성 지원 및 관련 글 조회

## 시스템 구성

```mermaid
flowchart LR
    U[사용자] --> F[Next.js 프론트엔드]
    F --> B[Spring Boot API]
    B --> D[(PostgreSQL / pgvector)]
    B --> O[AI 오케스트레이터]
    O --> A[OpenAI API]
    O --> D
    B --> G[Gmail API]
```

| 영역 | 기술 |
| --- | --- |
| 백엔드 | Java 21, Spring Boot, Gradle |
| 데이터 접근 | MyBatis, PostgreSQL 18, pgvector |
| AI | Spring AI, OpenAI Responses API, 채팅 및 임베딩 모델 |
| 인증 및 이메일 | Spring Security, Google OAuth 2.0, Gmail API |

## 로컬 실행

1. [데이터베이스 저장소](https://github.com/team-refund/gre_database)의 README에 따라 PostgreSQL을 실행합니다.
2. JDK 21을 준비하고, 백엔드 루트에서 환경 설정 파일을 생성합니다.

   ```powershell
   if (-not (Test-Path .env)) { Copy-Item .env.example .env }
   ```

3. `.env`에 PostgreSQL 접속 정보, OpenAI API 키, 사용할 모델을 설정합니다. Gmail 연동에는 Google OAuth 클라이언트 정보와 토큰 암호화 키가 필요합니다. 설정 항목은 [.env.example](.env.example)을 참고합니다.
4. 백엔드를 실행합니다.

   ```powershell
   .\gradlew.bat bootRun
   ```

기본 API 주소는 `http://localhost:8080`입니다. 웹 화면은 [프런트엔드 저장소](https://github.com/team-refund/gre-frontend)에서 별도로 실행합니다.

## 소스 구조

`src/main/java/com/teamrefund/gre/` 아래에서 도메인별 기능을 관리합니다.

| 경로 | 역할 |
| --- | --- |
| `controller/`, `dto/` | HTTP API 및 요청·응답 계약 |
| `service/` | 업무 규칙과 상태 전이, 트랜잭션 |
| `dao/`, `entity/` | 데이터 접근 및 데이터 모델 |
| `ai/`, `tool/` | AI 에이전트, 오케스트레이션 및 도구 |
| `config/`, `exception/` | 애플리케이션 설정과 예외 처리 |
| `src/main/resources/` | MyBatis 매퍼, AI 프롬프트, 애플리케이션 설정 |

## 설계 및 실험 문서

- [시스템 아키텍처](docs/SYSTEM_ARCHITECTURE.drawio) · [백엔드 계층](docs/BACKEND_LAYERS.drawio) · [백엔드 클래스](docs/BACKEND_CLASS.drawio) · [프런트엔드 계층](docs/FRONTEND_LAYERS.drawio)
- [오케스트레이터 실행 흐름 및 상태 전이](docs/orchestrator/ORCHESTRATOR_FLOW.md) · [트러블슈팅](docs/orchestrator/TROUBLESHOOTING.md)
- [사건 검토 활동](docs/case-review/CASE_REVIEW_ACTIVITY.drawio) · [정책 검토 흐름](docs/policyrag/POLICY_REVIEW_FLOW.md)
- [이메일 초안](docs/email/EMAIL_DRAFT_FLOW.md) · [이메일 승인 및 발송](docs/email/EMAIL_SEND_FLOW.md) · [Gmail 연동](docs/email/GMAIL_INTEGRATION_ACTIVITY.drawio)
- [커뮤니티 AI 글 작성](docs/community-ai-writing-279.drawio)
- [부하 테스트 결과 및 차트](docs/load-test/GRE_load_test_report_with_charts/GRE_load_test_report_with_charts.md) · [RAG 실험](docs/policyrag/experiments/RAG_EXPERIMENTS.md)

## 빌드 및 테스트

```powershell
.\gradlew.bat build
.\gradlew.bat test
.\gradlew.bat spotlessCheck
```

Windows 이외의 환경에서는 `./gradlew`를 사용합니다.

## 관련 저장소

- [gre-frontend](https://github.com/team-refund/gre-frontend) — Next.js 사용자 웹 애플리케이션
- [gre_database](https://github.com/team-refund/gre_database) — PostgreSQL 스키마, ERD, Docker 환경
