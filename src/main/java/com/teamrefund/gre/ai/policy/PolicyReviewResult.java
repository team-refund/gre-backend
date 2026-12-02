package com.teamrefund.gre.ai.policy;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import lombok.Data;

/** 정책 모듈의 통합 결과입니다. 서비스에서 사건 ID와 저장 결과 ID를 연결하고, 공개 JSON에서 제외된 검토 정보는 객체 접근자로 가져옵니다. */
@Data
public class PolicyReviewResult {
  /** DB 사건 ID입니다. */
  private Long caseId;

  /** 저장된 정책 RAG 결과의 DB ID입니다. 저장 전에는 null일 수 있습니다. */
  private Long policyRagResultId;

  /** 검색한 정책 근거의 충분성을 나타냅니다. */
  private PolicySearchStatus searchStatus;

  /** 검색된 정책으로 사용자 요구를 뒷받침할 수 있는지 설명하는 한국어 요약입니다. */
  private String searchNote;

  /** 검색된 공식 정책 조항 목록입니다. */
  private List<PolicyClause> clauses;

  /** 검색된 각 조항에 대한 적용 가능성 검토 목록입니다. */
  private List<ClauseReview> reviews;

  /** 분쟁 해결을 위해 추가로 필요한 사실·증빙을 설명하는 문자열입니다. */
  private String evidenceGaps;

  /** 조항 목록 순서에 대응하는 검색 유사도 점수입니다. 적용 확신도가 아닙니다. */
  private List<Double> similarityScores;

  @JsonCreator
  public PolicyReviewResult(
      @JsonProperty("caseId") Long caseId,
      @JsonProperty("policyRagResultId") Long policyRagResultId,
      @JsonProperty("searchStatus") PolicySearchStatus searchStatus,
      @JsonProperty("searchNote") String searchNote,
      @JsonProperty("clauses") List<PolicyClause> clauses,
      @JsonProperty("reviews") List<ClauseReview> reviews,
      @JsonProperty("evidenceGaps") String evidenceGaps,
      @JsonProperty("similarityScores") List<Double> similarityScores) {
    this.caseId = caseId;
    this.policyRagResultId = policyRagResultId;
    this.searchStatus = searchStatus;
    this.searchNote = searchNote;
    this.clauses = clauses;
    this.reviews = reviews;
    this.evidenceGaps = evidenceGaps;
    this.similarityScores = similarityScores;
  }
}
