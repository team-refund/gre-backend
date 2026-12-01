package com.teamrefund.gre.ai.email;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.teamrefund.gre.ai.orchestrator.AgentExecutionContext;
import com.teamrefund.gre.ai.orchestrator.CaseContext;
import com.teamrefund.gre.ai.policy.PolicyReviewResult;
import com.teamrefund.gre.ai.review.CaseReviewResult;
import java.util.List;
import lombok.Data;

/** 이메일 초안 작성을 위한 입력입니다. 수신자와 첨부 증빙은 저장 전에 서비스에서 검증합니다. */
@Data
public class EmailDraftRequest {
  /** 현재 작업이 속한 Run·사건·단계의 식별 정보입니다. */
  private AgentExecutionContext executionContext;

  /** 사건의 기본 정보와 사실·증빙·메일 참조입니다. */
  private CaseContext caseContext;

  /** 사건 검토 에이전트가 반환한 구조화 결과입니다. */
  private CaseReviewResult caseReviewResult;

  /** 정책 검색과 조항 적용 검토를 통합한 결과입니다. */
  private PolicyReviewResult policyReviewResult;

  /** 이메일 작성 목적 코드입니다. */
  private String purpose;

  /** 초안을 보낼 대상의 이메일 주소입니다. 실제 발송 전 서비스 검증이 필요합니다. */
  private String recipientEmail;

  /** 이메일 본문을 작성할 언어입니다. */
  private String language;

  /** 첨부할 증빙의 DB ID 목록입니다. */
  private List<Long> attachmentEvidenceIds;

  @JsonCreator
  public EmailDraftRequest(
      @JsonProperty("executionContext") AgentExecutionContext executionContext,
      @JsonProperty("caseContext") CaseContext caseContext,
      @JsonProperty("caseReviewResult") @JsonAlias("caseAnalysisResult")
          CaseReviewResult caseReviewResult,
      @JsonProperty("policyReviewResult") PolicyReviewResult policyReviewResult,
      @JsonProperty("purpose") String purpose,
      @JsonProperty("recipientEmail") String recipientEmail,
      @JsonProperty("language") String language,
      @JsonProperty("attachmentEvidenceIds") List<Long> attachmentEvidenceIds) {
    this.executionContext = executionContext;
    this.caseContext = caseContext;
    this.caseReviewResult = caseReviewResult;
    this.policyReviewResult = policyReviewResult;
    this.purpose = purpose;
    this.recipientEmail = recipientEmail;
    this.language = language;
    this.attachmentEvidenceIds = attachmentEvidenceIds;
  }
}
