package com.teamrefund.gre.dto.response.orchestrator;

import com.teamrefund.gre.entity.orchestrator.OrchestratorRun;
import com.teamrefund.gre.exception.OrchestratorFailure;
import java.util.List;
import lombok.Data;

/** SSE 재접속 시에도 동일하게 전달하는 현재 Run 상태 스냅샷입니다. */
@Data
public class RunProgressResponse {
  private Long runId;
  private Long caseId;
  private String status;
  private String nextAction;
  private List<RunStepResponse> steps;
  private String caseSummary;
  private String safeErrorCode;
  private boolean retryable;

  public RunProgressResponse(OrchestratorRun run, List<RunStepResponse> steps) {
    retryable =
        "FAILED".equals(run.getOrchestratorRunsStatus())
            && OrchestratorFailure.isRetryable(run.getErrorMessage());
    runId = run.getId();
    caseId = run.getCaseId();
    status = run.getOrchestratorRunsStatus();
    nextAction = run.getNextAction();
    this.steps = steps;
  }
}
