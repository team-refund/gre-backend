package com.teamrefund.gre.service.orchestrator.event;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.teamrefund.gre.ai.orchestrator.AgentStepResult;
import com.teamrefund.gre.controller.orchestrator.OrchestratorRunController;
import com.teamrefund.gre.entity.orchestrator.OrchestratorRun;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.exception.ErrorCode;
import com.teamrefund.gre.service.orchestrator.run.OrchestratorRunQueryService;
import com.teamrefund.gre.service.orchestrator.run.OrchestratorRunService;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

class OrchestratorEventServiceTest {
  private final OrchestratorRunQueryService queries = mock(OrchestratorRunQueryService.class);
  private final OrchestratorEventService events =
      new OrchestratorEventService(queries, Runnable::run);
  private final OrchestratorRunService retries = mock(OrchestratorRunService.class);
  private final OrchestratorRun run = new OrchestratorRun();
  private MockMvc mvc;

  @BeforeEach
  void prepare() {
    run.setId(11L);
    run.setCaseId(7L);
    run.setOrchestratorRunsStatus("PROCESSING");
    when(queries.getRun("test1", 11)).thenReturn(run);
    when(queries.getSteps(run))
        .thenReturn(
            List.of(
                new AgentStepResult(
                    "analysis",
                    null,
                    "INTERNAL_TOOL_NAME",
                    "Analysis",
                    "PROCESSING",
                    "Safe summary",
                    null)));
    mvc =
        MockMvcBuilders.standaloneSetup(new OrchestratorRunController(queries, events, retries))
            .build();
  }

  @Test
  void queuesProgressAndTerminalSnapshotWithoutSendingOnPublisherThread() {
    var delivery = new ArrayDeque<Runnable>();
    var queuedEvents = new OrchestratorEventService(queries, delivery::add);
    try (var emitters = mockConstruction(SseEmitter.class)) {
      var emitter = queuedEvents.subscribe("test1", 11);
      clearInvocations(emitter);
      queuedEvents.publishProgress(11, "REVIEWING", "Reviewing evidence");
      run.setOrchestratorRunsStatus("COMPLETED");
      queuedEvents.publish(11);
      verifyNoInteractions(emitter);
      assertThat(delivery).hasSize(1);
      delivery.remove().run();
      var order = inOrder(emitter);
      order.verify(emitter, times(2)).send(any(SseEmitter.SseEventBuilder.class));
      order.verify(emitter).complete();
    } catch (IOException exception) {
      throw new AssertionError(exception);
    }
  }

  @Test
  void acceptsRetryAndReturnsNewRunId() throws Exception {
    var next = new OrchestratorRun();
    next.setId(12L);
    next.setOrchestratorRunsStatus("PENDING");
    when(retries.retry("test1", 11)).thenReturn(next);
    mvc.perform(post("/api/orchestrator-runs/11/retry").principal(() -> "test1"))
        .andExpect(status().isAccepted())
        .andExpect(jsonPath("$.runId").value(12))
        .andExpect(jsonPath("$.status").value("PENDING"));
  }

  @Test
  void recoverableFailureExposesRetryFlagInSseAndQuery() throws Exception {
    run.setOrchestratorRunsStatus("FAILED");
    run.setErrorMessage("AI_RESPONSE_INVALID");
    mvc.perform(get("/api/orchestrator-runs/11").principal(() -> "test1"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.retryable").value(true));
    var response =
        mvc.perform(get("/api/orchestrator-runs/11/events").principal(() -> "test1")).andReturn();
    mvc.perform(asyncDispatch(response)).andExpect(status().isOk());
    assertThat(response.getResponse().getContentAsString())
        .contains("AI_RESPONSE_INVALID", "\"retryable\":true");
  }

  @Test
  void streamsInitialProgressAndTerminalSnapshotThenRemovesSubscription() throws Exception {
    var response =
        mvc.perform(get("/api/orchestrator-runs/11/events").principal(() -> "test1"))
            .andExpect(request().asyncStarted())
            .andReturn();
    assertThat(response.getResponse().getContentAsString())
        .contains("event:run-updated", "\"runId\":11", "PROCESSING", "Safe summary")
        .doesNotContain("INTERNAL_TOOL_NAME", "agentOrTool");
    events.heartbeat();
    assertThat(response.getResponse().getContentAsString()).contains(":keepalive");
    run.setOrchestratorRunsStatus("COMPLETED");
    events.publish(11);
    mvc.perform(asyncDispatch(response)).andExpect(status().isOk());
    assertThat(response.getResponse().getContentAsString()).contains("COMPLETED");
    clearInvocations(queries);
    events.publish(11);
    events.heartbeat();
    verifyNoInteractions(queries);
  }

  @Test
  void streamsProgressWithoutQueryingRunOrIncludingInternalData() throws Exception {
    var response =
        mvc.perform(get("/api/orchestrator-runs/11/events").principal(() -> "test1")).andReturn();
    clearInvocations(queries);

    events.publishProgress(11, "ANALYZING_PHOTOS", "Analyzing photo 1 of 2");

    assertThat(response.getResponse().getContentAsString())
        .containsSubsequence("event:run-updated", "event:run-progress")
        .contains("\"stage\":\"ANALYZING_PHOTOS\"", "\"message\":\"Analyzing photo 1 of 2\"");
    verifyNoInteractions(queries);
  }

  @Test
  void disconnectedSubscriberIsRemovedWithoutCompletingItsAsyncContext() throws IOException {
    try (var emitters = mockConstruction(SseEmitter.class)) {
      var emitter = events.subscribe("test1", 11);
      doThrow(new IOException("Connection closed"))
          .when(emitter)
          .send(any(SseEmitter.SseEventBuilder.class));
      doThrow(new IllegalStateException("Async context already closed")).when(emitter).complete();

      assertThatCode(() -> events.publishProgress(11, "REVIEWING", "Reviewing evidence"))
          .doesNotThrowAnyException();

      verify(emitter, never()).complete();
      clearInvocations(queries, emitter);
      events.publish(11);
      events.heartbeat();
      verifyNoInteractions(queries, emitter);
    }
  }

  @Test
  void closesSubscriptionWhenRunLookupFails() {
    try (var emitters = mockConstruction(SseEmitter.class)) {
      var emitter = events.subscribe("test1", 11);
      when(queries.getRun("test1", 11)).thenThrow(new IllegalStateException("Run lookup failed"));
      clearInvocations(emitter);

      assertThatCode(() -> events.publish(11)).doesNotThrowAnyException();

      verify(emitter).complete();
      verifyNoMoreInteractions(emitter);
      clearInvocations(queries, emitter);
      events.publish(11);
      events.heartbeat();
      verifyNoInteractions(queries, emitter);
    }
  }

  @Test
  void terminalSnapshotToleratesConcurrentAsyncContextClosure() {
    try (var emitters = mockConstruction(SseEmitter.class)) {
      var emitter = events.subscribe("test1", 11);
      doThrow(new IllegalStateException("Async context already closed")).when(emitter).complete();
      run.setOrchestratorRunsStatus("COMPLETED");

      assertThatCode(() -> events.publish(11)).doesNotThrowAnyException();

      verify(emitter).complete();
      clearInvocations(queries, emitter);
      events.publish(11);
      verifyNoInteractions(queries, emitter);
    }
  }

  @Test
  void reconnectToCompletedRunReceivesCurrentSnapshotAndCloses() throws Exception {
    run.setOrchestratorRunsStatus("COMPLETED");
    when(queries.getCaseSummary(run)).thenReturn("Final case summary");
    var response =
        mvc.perform(get("/api/orchestrator-runs/11/events").principal(() -> "test1"))
            .andExpect(request().asyncStarted())
            .andReturn();
    mvc.perform(asyncDispatch(response)).andExpect(status().isOk());
    assertThat(response.getResponse().getContentAsString())
        .contains(
            "COMPLETED", "run-updated", "\"caseSummary\":\"Final case summary\"", "\"steps\":[]")
        .doesNotContain("Safe summary");
  }

  @Test
  void failedRunDoesNotExposeRawErrorMessage() throws Exception {
    run.setOrchestratorRunsStatus("FAILED");
    run.setErrorMessage("secret-token-and-stack");
    var response =
        mvc.perform(get("/api/orchestrator-runs/11/events").principal(() -> "test1")).andReturn();
    mvc.perform(asyncDispatch(response)).andExpect(status().isOk());
    assertThat(response.getResponse().getContentAsString())
        .contains("ORCHESTRATOR_EXECUTION_FAILED")
        .doesNotContain("secret-token-and-stack");
  }

  @Test
  void rejectsUnauthorizedSubscriptionBeforeRegistration() {
    when(queries.getRun("other", 11))
        .thenThrow(new BusinessException(ErrorCode.ORCHESTRATOR_RUN_NOT_FOUND));
    assertThatThrownBy(() -> events.subscribe("other", 11)).isInstanceOf(BusinessException.class);
    clearInvocations(queries);
    events.publish(11);
    verifyNoInteractions(queries);
  }

  @Test
  void cancellationPublishesTerminalStateAndClosesSubscription() throws Exception {
    var response =
        mvc.perform(get("/api/orchestrator-runs/11/events").principal(() -> "test1"))
            .andExpect(request().asyncStarted())
            .andReturn();
    run.setOrchestratorRunsStatus("CANCELLED");
    events.publish(11);
    mvc.perform(asyncDispatch(response)).andExpect(status().isOk());
    assertThat(response.getResponse().getContentAsString()).contains("CANCELLED");
    clearInvocations(queries);
    events.publish(11);
    verifyNoInteractions(queries);
  }
}
