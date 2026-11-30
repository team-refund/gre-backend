package com.teamrefund.gre.ai.analysis;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.teamrefund.gre.ai.orchestrator.AgentResultStatus;
import com.teamrefund.gre.ai.orchestrator.CaseContext;
import java.util.List;
import lombok.Data;

/** 개별 증빙의 분석 결과입니다. 저장 경로나 인증 정보, 예외 원문은 담지 않습니다. */
@Data
public class EvidenceAnalysisResult {
  /** DB 사건 ID입니다. */
  private Long caseId;

  /** 분석 대상 증빙의 DB ID입니다. */
  private Long evidenceId;

  /** 실행 상태입니다. 사건의 업무 상태와 구분합니다. */
  private AgentResultStatus status;

  /** 사용자에게 설명할 수 있는 한국어 결과 요약입니다. */
  private String summary;

  /** 출처와 확인 여부를 함께 기록한 사실 목록입니다. 모든 항목이 검증 완료인 것은 아닙니다. */
  private List<CaseContext.VerifiedFact> verifiedFacts;

  /** 판단에 필요한 추가 사실·증빙입니다. 사용자 질문 생성 여부는 지휘자가 결정합니다. */
  private List<String> missingInformation;

  /** 외부에 공개 가능한 오류 코드입니다. 예외 원문이나 인증 정보는 담지 않습니다. */
  private String safeErrorCode;

  @JsonCreator
  public EvidenceAnalysisResult(
      @JsonProperty("caseId") Long caseId,
      @JsonProperty("evidenceId") Long evidenceId,
      @JsonProperty("status") AgentResultStatus status,
      @JsonProperty("summary") String summary,
      @JsonProperty("verifiedFacts") List<CaseContext.VerifiedFact> verifiedFacts,
      @JsonProperty("missingInformation") List<String> missingInformation,
      @JsonProperty("safeErrorCode") String safeErrorCode) {
    this.caseId = caseId;
    this.evidenceId = evidenceId;
    this.status = status;
    this.summary = summary;
    this.verifiedFacts = verifiedFacts;
    this.missingInformation = missingInformation;
    this.safeErrorCode = safeErrorCode;
  }
}
