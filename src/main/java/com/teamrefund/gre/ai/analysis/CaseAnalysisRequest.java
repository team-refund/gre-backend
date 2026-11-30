package com.teamrefund.gre.ai.analysis;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.teamrefund.gre.ai.orchestrator.AgentExecutionContext;
import com.teamrefund.gre.ai.orchestrator.CaseContext;
import lombok.Data;

/** 사건 정보와 연결된 이메일·증빙을 분석하기 위한 입력입니다. */
@Data
public class CaseAnalysisRequest {
  /** 현재 작업이 속한 Run·사건·단계의 식별 정보입니다. */
  private AgentExecutionContext executionContext;

  /** 사건의 기본 정보와 사실·증빙·메일 참조입니다. */
  private CaseContext caseContext;

  @JsonCreator
  public CaseAnalysisRequest(
      @JsonProperty("executionContext") AgentExecutionContext executionContext,
      @JsonProperty("caseContext") CaseContext caseContext) {
    this.executionContext = executionContext;
    this.caseContext = caseContext;
  }
}
