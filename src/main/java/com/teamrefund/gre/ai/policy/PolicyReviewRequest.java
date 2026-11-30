package com.teamrefund.gre.ai.policy;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

/** 정책 모듈의 검색·검토 통합 입력입니다. 검색어 생성과 정책 검색은 정책 에이전트 내부에서 수행합니다. */
@Data
public class PolicyReviewRequest {
  /** 사건 분석 결과를 전달하는 문자열입니다. 정책 판단에 필요한 맥락과 확인 여부를 포함합니다. */
  private String caseAnalysis;

  /** 정책 검색 범위를 제한할 구매 플랫폼 식별값입니다. */
  private String platform;

  @JsonCreator
  public PolicyReviewRequest(
      @JsonProperty("caseAnalysis") String caseAnalysis,
      @JsonProperty("platform") String platform) {
    this.caseAnalysis = caseAnalysis;
    this.platform = platform;
  }
}
