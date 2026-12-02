package com.teamrefund.gre.ai.orchestrator;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

/** Run과 사건, 실행 단계를 연결하는 식별 정보입니다. 소유권은 서비스에서 별도로 검증합니다. */
@Data
public class AgentExecutionContext {
  /** 현재 실행 중인 Run의 DB ID입니다. */
  private Long runId;

  /** DB 사건 ID입니다. */
  private Long caseId;

  /** Run 안에서 실행 단계를 구분하는 식별자입니다. */
  private String stepId;

  /** 상위 단계의 식별자입니다. 최상위 단계이면 null입니다. */
  private String parentStepId;

  @JsonCreator
  public AgentExecutionContext(
      @JsonProperty("runId") Long runId,
      @JsonProperty("caseId") Long caseId,
      @JsonProperty("stepId") String stepId,
      @JsonProperty("parentStepId") String parentStepId) {
    this.runId = runId;
    this.caseId = caseId;
    this.stepId = stepId;
    this.parentStepId = parentStepId;
  }
}
