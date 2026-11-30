package com.teamrefund.gre.ai.analysis;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.teamrefund.gre.ai.orchestrator.AgentResultStatus;
import com.teamrefund.gre.ai.orchestrator.CaseContext;
import java.util.List;
import lombok.Data;

/** 사건 분석에서 확인한 사실과 출처, 추가로 필요한 정보 및 불확실성을 전달합니다. */
@Data
public class CaseAnalysisResult {
  /** DB 사건 ID입니다. */
  private Long caseId;

  /** 실행 상태입니다. 사건의 업무 상태와 구분합니다. */
  private AgentResultStatus status;

  /** 사용자에게 설명할 수 있는 한국어 결과 요약입니다. */
  private String summary;

  /** 출처와 확인 여부를 함께 기록한 사실 목록입니다. 모든 항목이 검증 완료인 것은 아닙니다. */
  private List<CaseContext.VerifiedFact> verifiedFacts;

  /** 분석에 사용한 사건 이메일의 DB ID 목록입니다. */
  private List<Long> reviewedMessageIds;

  /** 분석에 사용한 증빙의 DB ID 목록입니다. */
  private List<Long> reviewedEvidenceIds;

  /** 판단에 필요한 추가 사실·증빙입니다. 사용자 질문 생성 여부는 지휘자가 결정합니다. */
  private List<String> missingInformation;

  /** 현재 자료만으로 확정할 수 없는 사항입니다. */
  private List<String> uncertainties;

  /** 외부에 공개 가능한 오류 코드입니다. 예외 원문이나 인증 정보는 담지 않습니다. */
  private String safeErrorCode;

  @JsonCreator
  public CaseAnalysisResult(
      @JsonProperty("caseId") Long caseId,
      @JsonProperty("status") AgentResultStatus status,
      @JsonProperty("summary") String summary,
      @JsonProperty("verifiedFacts") List<CaseContext.VerifiedFact> verifiedFacts,
      @JsonProperty("reviewedMessageIds") List<Long> reviewedMessageIds,
      @JsonProperty("reviewedEvidenceIds") List<Long> reviewedEvidenceIds,
      @JsonProperty("missingInformation") List<String> missingInformation,
      @JsonProperty("uncertainties") List<String> uncertainties,
      @JsonProperty("safeErrorCode") String safeErrorCode) {
    this.caseId = caseId;
    this.status = status;
    this.summary = summary;
    this.verifiedFacts = verifiedFacts;
    this.reviewedMessageIds = reviewedMessageIds;
    this.reviewedEvidenceIds = reviewedEvidenceIds;
    this.missingInformation = missingInformation;
    this.uncertainties = uncertainties;
    this.safeErrorCode = safeErrorCode;
  }
}
