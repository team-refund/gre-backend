package com.teamrefund.gre.service.orchestrator.execution;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.openai.errors.OpenAIIoException;
import com.teamrefund.gre.ai.orchestrator.*;
import com.teamrefund.gre.dao.orchestrator.OrchestratorRunDao;
import com.teamrefund.gre.entity.orchestrator.OrchestratorRun;
import com.teamrefund.gre.exception.AgentException;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.exception.ErrorCode;
import com.teamrefund.gre.exception.OrchestratorRunCancelledException;
import com.teamrefund.gre.service.orchestrator.context.OrchestratorContextService;
import com.teamrefund.gre.service.orchestrator.context.OrchestratorStateService;
import com.teamrefund.gre.service.orchestrator.event.OrchestratorEventService;
import com.teamrefund.gre.service.orchestrator.run.OrchestratorCompletionService;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import tools.jackson.databind.json.JsonMapper;

class OrchestratorRunWorkerTest {
  private final OrchestratorRunDao runs = mock(OrchestratorRunDao.class);

  @SuppressWarnings("unchecked")
  private final ObjectProvider<OrchestratorEngine> engines = mock(ObjectProvider.class);

  private final OrchestratorEngine engine = mock(OrchestratorEngine.class);
  private final OrchestratorEventService events = mock(OrchestratorEventService.class);
  private final OrchestratorContextService contexts = mock(OrchestratorContextService.class);
  private final OrchestratorCompletionService completion =
      mock(OrchestratorCompletionService.class);
  private final OrchestratorStateService states = new OrchestratorStateService();
  private final SimpleMeterRegistry metrics = new SimpleMeterRegistry();
  private final OrchestratorRunWorker worker =
      new OrchestratorRunWorker(
          runs,
          engines,
          events,
          contexts,
          completion,
          states,
          JsonMapper.builder().build(),
          metrics);

  @BeforeEach
  void prepare() {
    when(runs.claimPending(11)).thenReturn(1);
    var run = new OrchestratorRun();
    run.setId(11L);
    run.setCaseId(7L);
    run.setCreatedAt(Instant.now().minusSeconds(1));
    run.setTriggerType("CASE_CREATED");
    run.setOrchestratorRunsStatus("PROCESSING");
    when(runs.findById(11)).thenReturn(run);
    when(engines.getIfAvailable()).thenReturn(engine);
    when(contexts.load(7))
        .thenReturn(
            new CaseContext(
                7L,
                "ANALYZING",
                "REFUND_DELAY",
                "Store",
                "example.com",
                null,
                null,
                129000L,
                "Refund",
                List.of(),
                List.of(),
                List.of()));
    when(runs.updateProgress(eq(11L), anyString())).thenReturn(1);
  }

  @Test
  void savesProgressBeforePublishingAndCompletesBeforeFinalNotification() {
    when(engine.execute(any(), anyString(), any()))
        .thenAnswer(
            call -> {
              Consumer<AgentStepResult> callback = call.getArgument(2);
              callback.accept(
                  new AgentStepResult("analysis", null, "Analysis", "COMPLETED", "Summary", null));
              return new OrchestratorEngine.Result("FINISH_RUN", "{}");
            });
    worker.execute(11);
    var order = inOrder(runs, events, completion);
    order.verify(runs).claimPending(11);
    order.verify(events).publish(11);
    order.verify(runs).updateProgress(eq(11L), contains("analysis"));
    order.verify(events).publish(11);
    order.verify(completion).complete(eq(11L), any(), argThat(steps -> steps.size() == 1));
    order.verify(events).publish(11);
    assertThat(states.getSteps(11)).isEmpty();
  }

  @Test
  void recordsSubAgentFailureCodeAndFailedStage() {
    when(engine.execute(any(), anyString(), any()))
        .thenThrow(new AgentException("CASE_REVIEW_FAILED"));
    worker.execute(11);
    verify(runs).markFailed(eq(11L), eq("CASE_REVIEW_FAILED"), contains("FAILED"));
    verifyNoInteractions(completion);
    assertThat(states.getSteps(11)).isEmpty();
  }

  @Test
  void recordsActiveEmailDraftFailureWithItsStage() {
    when(engine.execute(any(), anyString(), any()))
        .thenAnswer(
            call -> {
              Consumer<AgentStepResult> callback = call.getArgument(2);
              callback.accept(
                  new AgentStepResult(
                      "email-draft",
                      "orchestrator",
                      "EMAIL_DRAFT",
                      "Draft",
                      "PROCESSING",
                      "",
                      null));
              throw new BusinessException(ErrorCode.EMAIL_DRAFT_GENERATION_FAILED);
            });

    worker.execute(11);

    verify(runs)
        .markFailed(
            eq(11L),
            eq("EMAIL_DRAFT_GENERATION_FAILED"),
            argThat(
                snapshot ->
                    snapshot.contains("\"stepId\":\"email-draft\"")
                        && !snapshot.contains("\"status\":\"PROCESSING\"")));
    verifyNoInteractions(completion);
    assertThat(
            metrics
                .get("gre.orchestrator.agent.duration")
                .tags("agent", "EMAIL_DRAFT", "outcome", "interrupted")
                .timer()
                .count())
        .isEqualTo(1);
    assertThat(
            metrics
                .get("gre.orchestrator.run.duration")
                .tags("phase", "queue", "outcome", "started")
                .timer()
                .count())
        .isEqualTo(1);
    assertThat(
            metrics
                .get("gre.orchestrator.run.duration")
                .tags("phase", "total", "outcome", "failed")
                .timer()
                .count())
        .isEqualTo(1);
  }

  @Test
  void draftProgressWriteFailureKeepsGeneralExecutionCode() {
    when(runs.updateProgress(eq(11L), anyString()))
        .thenThrow(new IllegalStateException("progress write failed"));
    when(engine.execute(any(), anyString(), any()))
        .thenAnswer(
            call -> {
              Consumer<AgentStepResult> callback = call.getArgument(2);
              callback.accept(
                  new AgentStepResult(
                      "email-draft",
                      "orchestrator",
                      "EMAIL_DRAFT",
                      "Draft",
                      "PROCESSING",
                      "",
                      null));
              return null;
            });

    worker.execute(11);

    verify(runs).markFailed(eq(11L), eq("ORCHESTRATOR_EXECUTION_FAILED"), anyString());
    verifyNoInteractions(completion);
  }

  @Test
  void retriesFailureWriteAfterDatabaseRecoveryWithoutRerunningAnalysis() {
    var original = AgentException.invalidResponse("invalid model response");
    var unavailable = new IllegalStateException("database unavailable");
    when(engine.execute(any(), anyString(), any())).thenThrow(original);
    when(runs.markFailed(eq(11L), eq("AI_RESPONSE_INVALID"), anyString()))
        .thenThrow(unavailable)
        .thenThrow(unavailable)
        .thenReturn(1);

    worker.execute(11);
    worker.retryPendingFailureWrites();
    worker.retryPendingFailureWrites();
    worker.retryPendingFailureWrites();

    assertThat(original.getSuppressed()).containsExactly(unavailable);
    verify(runs, times(3)).markFailed(eq(11L), eq("AI_RESPONSE_INVALID"), contains("FAILED"));
    verify(engine).execute(any(), anyString(), any());
    verify(events, times(3)).publish(11);
    verifyNoInteractions(completion);
  }

  @Test
  void discardsPendingFailureWriteWhenRunIsNoLongerProcessing() {
    when(engine.execute(any(), anyString(), any()))
        .thenThrow(AgentException.invalidResponse("bad"));
    when(runs.markFailed(eq(11L), eq("AI_RESPONSE_INVALID"), anyString()))
        .thenThrow(new IllegalStateException("database unavailable"))
        .thenReturn(0);

    worker.execute(11);
    worker.retryPendingFailureWrites();
    worker.retryPendingFailureWrites();

    verify(runs, times(2)).markFailed(eq(11L), eq("AI_RESPONSE_INVALID"), anyString());
    verify(engine).execute(any(), anyString(), any());
    verify(events, times(2)).publish(11);
  }

  @Test
  void recordsRecoverableNetworkFailureAfterSdkRetries() {
    when(engine.execute(any(), anyString(), any())).thenThrow(new OpenAIIoException("timeout"));
    worker.execute(11);
    verify(runs).markFailed(eq(11L), eq("AI_REQUEST_FAILED"), anyString());
    verifyNoInteractions(completion);
  }

  @Test
  void recordsInvalidModelDecisionAsRecoverable() {
    when(engine.execute(any(), anyString(), any()))
        .thenThrow(AgentException.invalidResponse("invalid question"));
    worker.execute(11);
    verify(runs).markFailed(eq(11L), eq("AI_RESPONSE_INVALID"), anyString());
  }

  @Test
  void doesNotExecuteUnclaimedRun() {
    when(runs.claimPending(11)).thenReturn(0);
    worker.execute(11);
    verifyNoInteractions(engine, events, completion, contexts);
  }

  @Test
  void cancelledExecutionDoesNotSaveFailureOrCompleteAndClearsMemory() {
    when(engine.execute(any(), anyString(), any()))
        .thenThrow(new OrchestratorRunCancelledException(11));
    worker.execute(11);
    verify(runs, never()).markFailed(anyLong(), anyString(), anyString());
    verifyNoInteractions(completion);
    assertThat(states.getSteps(11)).isEmpty();
  }

  @Test
  void initialNotificationFailureStillRecordsFailureAndClearsState() {
    doThrow(new IllegalStateException("notification failed")).doNothing().when(events).publish(11);
    worker.execute(11);
    verify(runs).markFailed(eq(11L), eq("ORCHESTRATOR_EXECUTION_FAILED"), anyString());
    verify(events, times(2)).publish(11);
    verifyNoInteractions(engine, completion);
    assertThat(states.getSteps(11)).isEmpty();
  }

  @Test
  void lateProgressAfterCompletionDoesNotRecordAnotherFailure() {
    when(runs.updateProgress(eq(11L), anyString())).thenReturn(0);
    when(engine.execute(any(), anyString(), any()))
        .thenAnswer(
            call -> {
              runs.findById(11).setOrchestratorRunsStatus("COMPLETED");
              Consumer<AgentStepResult> callback = call.getArgument(2);
              callback.accept(
                  new AgentStepResult("analysis", null, "Analysis", "COMPLETED", "Summary", null));
              return new OrchestratorEngine.Result("FINISH_RUN", "{}");
            });

    worker.execute(11);

    verify(runs, never()).markFailed(anyLong(), anyString(), anyString());
    verifyNoInteractions(completion);
    assertThat(states.getSteps(11)).isEmpty();
  }

  @Test
  void progressWriteFailurePreventsCompletion() {
    when(runs.updateProgress(eq(11L), anyString())).thenReturn(0);
    when(engine.execute(any(), anyString(), any()))
        .thenAnswer(
            call -> {
              Consumer<AgentStepResult> callback = call.getArgument(2);
              callback.accept(
                  new AgentStepResult("analysis", null, "Analysis", "PROCESSING", "Summary", null));
              return new OrchestratorEngine.Result("FINISH_RUN", "{}");
            });
    worker.execute(11);
    verify(runs).markFailed(eq(11L), eq("ORCHESTRATOR_EXECUTION_FAILED"), anyString());
    verifyNoInteractions(completion);
  }
}
