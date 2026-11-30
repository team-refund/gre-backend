package com.teamrefund.gre.ai.orchestrator;

/** 하위 에이전트 작업의 실행 결과 상태입니다. */
public enum AgentResultStatus {
  /** 작업을 정상적으로 완료했습니다. */
  COMPLETED,
  /** 작업 실행에 실패했습니다. */
  FAILED
}
