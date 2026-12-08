package com.teamrefund.gre.ai.orchestrator;

import com.teamrefund.gre.ai.review.CaseReviewResult;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.chat.model.ToolContext;

/** 지휘자 도구가 공유하는 서버 측 Run 범위와 콜백입니다. */
@Getter
@RequiredArgsConstructor
public final class OrchestratorToolContext {
  private static final String KEY = "orchestratorToolContext";

  private final String loginId;
  private final OrchestratorState state;
  private final AgentExecutionContext caseReviewExecution;
  private final Runnable cancellationCheck;
  private final Consumer<AgentStepResult> progress;
  private final Consumer<CaseReviewResult> caseReviewResultConsumer;
  private final OrchestratorToolAttempts attempts = new OrchestratorToolAttempts();
  private boolean reviewsInvalidatedByEvidence;

  public ToolContext toToolContext() {
    return new ToolContext(Map.of(KEY, this));
  }

  public static Optional<OrchestratorToolContext> find(ToolContext context) {
    if (context != null && context.getContext().get(KEY) instanceof OrchestratorToolContext scope) {
      return Optional.of(scope);
    }
    return Optional.empty();
  }

  public void checkCancellation() {
    if (cancellationCheck != null) {
      cancellationCheck.run();
    }
  }

  public void acceptCaseReviewResult(CaseReviewResult result) {
    if (caseReviewResultConsumer != null) {
      caseReviewResultConsumer.accept(result);
    }
  }

  public void invalidateReviewsAfterEvidenceChange() {
    reviewsInvalidatedByEvidence |=
        state.getCaseReviewResult() != null || state.getPolicyReviewResult() != null;
    state.setCaseReviewResult(null);
    state.setPolicyReviewResult(null);
  }
}
