package com.teamrefund.gre.dto.response.cases;

import com.teamrefund.gre.dto.response.orchestrator.OrchestratorRunResponse;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import lombok.Value;

/** 사건 상세 화면의 응답입니다. 사건 상태와 개별 Run·초안·증빙 상태는 각각 구분합니다. */
@Value
public class CaseDetailResponse {
  long id;
  String title;
  String caseType;
  String status;
  String merchantName;
  String merchantEmail;
  String purchaseSite;
  String orderNumber;
  LocalDate purchaseDate;
  Long paymentAmount;
  Instant createdAt;
  Instant updatedAt;
  Instant resolvedAt;

  /** 사용자가 마지막으로 제출한 요구사항입니다. 수정 이력이 없으면 최초 입력입니다. */
  String requirement;

  /** 최신 Run의 조회 정보입니다. Run 완료가 사건 해결 완료를 의미하지는 않습니다. */
  OrchestratorRunResponse latestRun;

  /** 제목·상태 등 이메일 초안 목록에 필요한 요약입니다. */
  List<EmailDraftSummary> emailDrafts;

  /** 파일 저장 경로를 제외한 증빙 정보입니다. */
  List<CaseEvidenceResponse> evidences;

  /** 초안 본문이나 발송 시도 정보와 구분되는 목록용 요약입니다. */
  @Value
  public static class EmailDraftSummary {
    long id;
    String subject;
    String status;
    Instant updatedAt;
  }
}
