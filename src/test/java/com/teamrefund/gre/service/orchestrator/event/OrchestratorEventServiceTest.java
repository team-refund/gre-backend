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
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class OrchestratorEventServiceTest {
  private final OrchestratorRunQueryService queries = mock(OrchestratorRunQueryService.class);
  private final OrchestratorEventService events = new OrchestratorEventService(queries);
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
