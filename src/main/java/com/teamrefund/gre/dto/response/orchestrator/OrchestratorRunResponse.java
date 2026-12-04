package com.teamrefund.gre.dto.response.orchestrator;

import com.teamrefund.gre.ai.orchestrator.AgentStepResult;
import com.teamrefund.gre.entity.orchestrator.OrchestratorRun;
import com.teamrefund.gre.exception.OrchestratorFailure;
import java.time.Instant;
import java.util.List;
import lombok.Value;

@Value
public class OrchestratorRunResponse {
  long id;
  long caseId;
  String triggerType;
  String status;
  String nextAction;
  Instant createdAt;
  Instant updatedAt;
  Instant completedAt;
  List<RunStepResponse> steps;
  String caseSummary;
  String decisionReason;
  List<CaseSummarySourceResponse> caseSummarySources;
  boolean retryable;

  public OrchestratorRunResponse(OrchestratorRun run) {
    this(run, List.of());
  }

  public OrchestratorRunResponse(OrchestratorRun run, List<AgentStepResult> steps) {
    this(run, steps, null);
  }

  public OrchestratorRunResponse(
      OrchestratorRun run, List<AgentStepResult> steps, String caseSummary) {
    this(run, steps, caseSummary, List.of());
  }

  public OrchestratorRunResponse(
      OrchestratorRun run,
      List<AgentStepResult> steps,
      String caseSummary,
      List<CaseSummarySourceResponse> caseSummarySources) {
    this(run, steps, caseSummary, caseSummarySources, null);
  }

  public OrchestratorRunResponse(
      OrchestratorRun run,
      List<AgentStepResult> steps,
      String caseSummary,
      List<CaseSummarySourceResponse> caseSummarySources,
      String decisionReason) {
    this.decisionReason = decisionReason;
    retryable =
        "FAILED".equals(run.getOrchestratorRunsStatus())
            && OrchestratorFailure.isRetryable(run.getErrorMessage());
    this.caseSummary = caseSummary;
    this.caseSummarySources = caseSummarySources;
    this.steps = steps.stream().map(RunStepResponse::new).toList();
    id = run.getId();
    caseId = run.getCaseId();
    triggerType = run.getTriggerType();
    status = run.getOrchestratorRunsStatus();
    nextAction = run.getNextAction();
    createdAt = run.getCreatedAt();
    updatedAt = run.getUpdatedAt();
    completedAt = run.getCompletedAt();
  }
}
