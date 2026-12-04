package com.teamrefund.gre.service.orchestrator.execution;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.openai.errors.OpenAIIoException;
import com.teamrefund.gre.ai.orchestrator.*;
import com.teamrefund.gre.dao.orchestrator.OrchestratorRunDao;
import com.teamrefund.gre.entity.orchestrator.OrchestratorRun;
import com.teamrefund.gre.exception.AiResponseException;
import com.teamrefund.gre.exception.OrchestratorExecutionException;
import com.teamrefund.gre.exception.OrchestratorRunCancelledException;
import com.teamrefund.gre.service.orchestrator.context.OrchestratorContextService;
import com.teamrefund.gre.service.orchestrator.context.OrchestratorStateService;
import com.teamrefund.gre.service.orchestrator.event.OrchestratorEventService;
import com.teamrefund.gre.service.orchestrator.run.OrchestratorCompletionService;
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
  private final OrchestratorRunWorker worker =
      new OrchestratorRunWorker(
          runs, engines, events, contexts, completion, states, JsonMapper.builder().build());

  @BeforeEach
  void prepare() {
    when(runs.claimPending(11)).thenReturn(1);
    var run = new OrchestratorRun();
    run.setId(11L);
    run.setCaseId(7L);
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
        .thenThrow(new OrchestratorExecutionException("CASE_REVIEW_FAILED"));
    worker.execute(11);
    verify(runs).updateProgress(eq(11L), contains("FAILED"));
    verify(runs).markFailed(11, "CASE_REVIEW_FAILED");
    verifyNoInteractions(completion);
    assertThat(states.getSteps(11)).isEmpty();
  }

  @Test
  void recordsRecoverableNetworkFailureAfterSdkRetries() {
    when(engine.execute(any(), anyString(), any())).thenThrow(new OpenAIIoException("timeout"));
    worker.execute(11);
    verify(runs).markFailed(11, "AI_REQUEST_FAILED");
    verifyNoInteractions(completion);
  }

  @Test
  void recordsInvalidModelDecisionAsRecoverable() {
    when(engine.execute(any(), anyString(), any()))
        .thenThrow(new AiResponseException("invalid question"));
    worker.execute(11);
    verify(runs).markFailed(11, "AI_RESPONSE_INVALID");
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
    verify(runs, never()).markFailed(anyLong(), anyString());
    verifyNoInteractions(completion);
    assertThat(states.getSteps(11)).isEmpty();
  }

  @Test
  void initialNotificationFailureStillRecordsFailureAndClearsState() {
    doThrow(new IllegalStateException("notification failed")).doNothing().when(events).publish(11);
    worker.execute(11);
    verify(runs).markFailed(11, "ORCHESTRATOR_EXECUTION_FAILED");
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

    verify(runs, never()).markFailed(anyLong(), anyString());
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
    verify(runs).markFailed(11, "ORCHESTRATOR_EXECUTION_FAILED");
    verifyNoInteractions(completion);
  }
}
