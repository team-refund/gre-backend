package com.teamrefund.gre.ai.policy;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

/** 정책 모듈에서 검색한 조항입니다. 공식 원문과 출처 URL을 보존합니다. */
@Data
public class PolicyClause {
  /** 검색된 정책 조각의 식별자입니다. 원문과 검토 결과를 연결합니다. */
  private String chunkId;

  /** 정책 문서의 이름입니다. */
  private String policyName;

  /** 변형하지 않은 영어 정책 원문입니다. */
  private String originalTextEn;

  /** 정책 원문을 확인할 수 있는 공식 URL입니다. */
  private String officialUrl;

  @JsonCreator
  public PolicyClause(
      @JsonProperty("chunkId") String chunkId,
      @JsonProperty("policyName") String policyName,
      @JsonProperty("originalTextEn") String originalTextEn,
      @JsonProperty("officialUrl") String officialUrl) {
    this.chunkId = chunkId;
    this.policyName = policyName;
    this.originalTextEn = originalTextEn;
    this.officialUrl = officialUrl;
  }
}
