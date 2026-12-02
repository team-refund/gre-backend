package com.teamrefund.gre.dto.response.orchestrator;

import com.teamrefund.gre.ai.orchestrator.AgentStepResult;
import lombok.Data;

/** 화면에 표시할 단계 정보입니다. 내부 도구 정보와 원문 자료는 포함하지 않습니다. */
@Data
public class RunStepResponse {
  private String stepId;
  private String parentStepId;
  private String label;
  private String status;
  private String summary;
  private String safeErrorCode;

  public RunStepResponse(AgentStepResult step) {
    stepId = step.getStepId();
    parentStepId = step.getParentStepId();
    label = step.getLabel();
    status = step.getStatus();
    summary = step.getSummary();
    safeErrorCode = step.getSafeErrorCode();
  }
}
