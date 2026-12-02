package com.teamrefund.gre.exception;

/** 새 Run으로 대체된 작업을 정상 중단하기 위한 내부 예외입니다. 실패 상태로 바꾸지 않습니다. */
public class OrchestratorRunCancelledException extends RuntimeException {
  public OrchestratorRunCancelledException(long runId) {
    super("Orchestrator run was cancelled: " + runId);
  }
}
