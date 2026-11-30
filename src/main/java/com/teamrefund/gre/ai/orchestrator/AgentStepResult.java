package com.teamrefund.gre.ai.orchestrator;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

/** 지휘자 실행 단계의 진행 정보입니다. 화면에 표시할 수 있는 요약과 오류 코드만 담습니다. */
@Data
public class AgentStepResult {
  /** Run 안에서 실행 단계를 구분하는 식별자입니다. */
  private String stepId;

  /** 상위 단계의 식별자입니다. 최상위 단계이면 null입니다. */
  private String parentStepId;

  /** 이 단계를 수행한 에이전트 또는 도구의 식별명입니다. */
  private String agentOrTool;

  /** 화면에 표시할 한국어 단계 이름입니다. */
  private String label;

  /** 실행 상태입니다. 사건의 업무 상태와 구분합니다. */
  private String status;

  /** 사용자에게 설명할 수 있는 한국어 결과 요약입니다. */
  private String summary;

  /** 외부에 공개 가능한 오류 코드입니다. 예외 원문이나 인증 정보는 담지 않습니다. */
  private String safeErrorCode;

  public AgentStepResult(
      String stepId,
      String parentStepId,
      String label,
      String status,
      String summary,
      String safeErrorCode) {
    this(stepId, parentStepId, null, label, status, summary, safeErrorCode);
  }

  @JsonCreator
  public AgentStepResult(
      @JsonProperty("stepId") String stepId,
      @JsonProperty("parentStepId") String parentStepId,
      @JsonProperty("agentOrTool") String agentOrTool,
      @JsonProperty("label") String label,
      @JsonProperty("status") String status,
      @JsonProperty("summary") String summary,
      @JsonProperty("safeErrorCode") String safeErrorCode) {
    this.stepId = stepId;
    this.parentStepId = parentStepId;
    this.agentOrTool = agentOrTool;
    this.label = label;
    this.status = status;
    this.summary = summary;
    this.safeErrorCode = safeErrorCode;
  }
}
