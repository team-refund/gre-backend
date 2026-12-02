package com.teamrefund.gre.ai.policy;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

/** 정책 조항별 적용 검토 결과입니다. 추가 확인 사항은 null이 가능한 문자열입니다. */
@Data
public class ClauseReview {
  /** 검색된 정책 조각의 식별자입니다. 원문과 검토 결과를 연결합니다. */
  private String chunkId;

  /** 이 사건에 대한 해당 조항의 적용 가능성입니다. */
  private PolicyApplicability applicability;

  /** 판단의 한국어 근거입니다. */
  private String reason;

  /** 해당 조항 판단에 필요한 추가 사실·증빙입니다. 없으면 null인 문자열입니다. */
  private String missingInformation;

  @JsonCreator
  public ClauseReview(
      @JsonProperty("chunkId") String chunkId,
      @JsonProperty("applicability") PolicyApplicability applicability,
      @JsonProperty("reason") String reason,
      @JsonProperty("missingInformation") String missingInformation) {
    this.chunkId = chunkId;
    this.applicability = applicability;
    this.reason = reason;
    this.missingInformation = missingInformation;
  }
}
