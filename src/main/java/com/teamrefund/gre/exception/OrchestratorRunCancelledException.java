package com.teamrefund.gre.exception;

/** Run 작업이 더 이상 실행 중 상태에 쓸 수 없을 때 정상 중단하는 내부 예외입니다. */
public class OrchestratorRunCancelledException extends RuntimeException {
  public OrchestratorRunCancelledException(long runId) {
    this(runId, "CANCELLED");
  }

  public OrchestratorRunCancelledException(long runId, String status) {
    super("Orchestrator run " + runId + " is no longer processing: " + status);
  }
}
