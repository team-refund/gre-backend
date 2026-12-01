package com.teamrefund.gre.ai.relief;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.teamrefund.gre.ai.orchestrator.AgentExecutionContext;
import com.teamrefund.gre.ai.orchestrator.CaseContext;
import com.teamrefund.gre.ai.policy.PolicyReviewResult;
import com.teamrefund.gre.ai.review.CaseReviewResult;
import java.util.List;
import lombok.Data;

/** 사건 사실과 정책 검토 결과를 바탕으로 피해구제 자료 작성을 요청합니다. */
@Data
public class ReliefDocumentRequest {
  /** 현재 작업이 속한 Run·사건·단계의 식별 정보입니다. */
  private AgentExecutionContext executionContext;

  /** 사건의 기본 정보와 사실·증빙·메일 참조입니다. */
  private CaseContext caseContext;

  /** 사건 검토 에이전트가 반환한 구조화 결과입니다. */
  private CaseReviewResult caseReviewResult;

  /** 정책 검색과 조항 적용 검토를 통합한 결과입니다. */
  private PolicyReviewResult policyReviewResult;

  /** 사건에 연결된 증빙의 DB ID 목록입니다. */
  private List<Long> evidenceIds;

  @JsonCreator
  public ReliefDocumentRequest(
      @JsonProperty("executionContext") AgentExecutionContext executionContext,
      @JsonProperty("caseContext") CaseContext caseContext,
      @JsonProperty("caseReviewResult") @JsonAlias("caseAnalysisResult")
          CaseReviewResult caseReviewResult,
      @JsonProperty("policyReviewResult") PolicyReviewResult policyReviewResult,
      @JsonProperty("evidenceIds") List<Long> evidenceIds) {
    this.executionContext = executionContext;
    this.caseContext = caseContext;
    this.caseReviewResult = caseReviewResult;
    this.policyReviewResult = policyReviewResult;
    this.evidenceIds = evidenceIds;
  }
}
