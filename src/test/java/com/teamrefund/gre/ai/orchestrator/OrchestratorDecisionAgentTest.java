package com.teamrefund.gre.ai.orchestrator;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.teamrefund.gre.ai.review.CaseReviewResult;
import com.teamrefund.gre.exception.OrchestratorRunCancelledException;
import com.teamrefund.gre.service.image.ImageAnalysisService;
import com.teamrefund.gre.service.orchestrator.policy.OrchestratorPolicyService;
import com.teamrefund.gre.service.review.CaseReviewService;
import com.teamrefund.gre.tool.image.ImageAnalysisTools;
import com.teamrefund.gre.tool.policy.PolicyReviewTools;
import com.teamrefund.gre.tool.review.CaseReviewTools;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ToolContext;
import tools.jackson.databind.json.JsonMapper;

class OrchestratorDecisionAgentTest {
  @Test
  void cancellationAfterModelResponsePreventsCallingTools() {
    var check = mock(Runnable.class);
    doNothing().doThrow(new OrchestratorRunCancelledException(11)).when(check).run();
    when(client.create(anyString(), anyMap()))
        .thenReturn(
            response(
                """
        {"status":"completed","output":[{"type":"function_call","name":"review_case","call_id":"c","arguments":"{}"}]}
        """));
    var context = new ToolContext(Map.of(CaseReviewTools.CHECK_CANCELLATION, check));
    assertThatThrownBy(() -> agent.decide(state(), "Prompt", context))
        .isInstanceOf(OrchestratorRunCancelledException.class);
    verifyNoInteractions(reviews);
    verify(client).create(anyString(), anyMap());
  }

  private final JsonMapper json = JsonMapper.builder().build();
  private final OrchestratorResponsesClient client = mock(OrchestratorResponsesClient.class);
  private final CaseReviewService reviews = mock(CaseReviewService.class);
  private final OrchestratorDecisionAgent agent =
      new OrchestratorDecisionAgent(
          client,
          json,
          new CaseReviewTools(reviews),
          new PolicyReviewTools(mock(OrchestratorPolicyService.class)),
          new ImageAnalysisTools(mock(ImageAnalysisService.class)),
          "gpt-6.2-sol",
          "low");

  private Map<String, Object> response(String text) {
    return json.readValue(
        text, new tools.jackson.core.type.TypeReference<Map<String, Object>>() {});
  }

  private OrchestratorState state() {
    return new OrchestratorState(11, "CASE_CREATED", null, List.of());
  }

  private String decisionOutput() {
    var text =
        "{\"nextAction\":\"FINISH_RUN\",\"reason\":\"Reviewed\",\"supportingEvidenceIds\":[],\"requiredInformation\":[],\"draftPurpose\":null}";
    return json.writeValueAsString(
        Map.of(
            "status",
            "completed",
            "output",
            List.of(
                Map.of(
                    "type",
                    "message",
                    "role",
                    "assistant",
                    "content",
                    List.of(Map.of("type", "output_text", "text", text))))));
  }

  @Test
  void usesResponsesReasoningAndReplaysToolAndEncryptedReasoningWithServerScope() {
    var review =
        new CaseReviewResult(
            7L,
            AgentResultStatus.COMPLETED,
            "Summary",
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            null);
    when(reviews.review(eq("test1"), any(), any())).thenReturn(review);
    var received = new AtomicReference<CaseReviewResult>();
    CaseReviewTools.Progress progress = step -> {};
    CaseReviewTools.ResultConsumer result = received::set;
    var context =
        new ToolContext(
            Map.of(
                CaseReviewTools.LOGIN_ID,
                "test1",
                CaseReviewTools.EXECUTION_CONTEXT,
                new AgentExecutionContext(11L, 7L, "case-review", "orchestrator"),
                CaseReviewTools.PROGRESS,
                progress,
                CaseReviewTools.RESULT,
                result));
    when(client.create(eq("gpt-6.2-sol"), anyMap()))
        .thenReturn(
            response(
                """
          {"status":"completed","output":[
           {"id":"rs_1","type":"reasoning","summary":[],"encrypted_content":"encrypted-test"},
           {"id":"fc_1","type":"function_call","call_id":"call_1","name":"review_case","arguments":"{}"}]}
          """),
            response(decisionOutput()));
    assertThat(agent.decide(state(), "한국어 지휘자 지시", context).getNextAction())
        .isEqualTo(NextAction.FINISH_RUN);
    assertThat(received.get()).isSameAs(review);
    org.mockito.ArgumentCaptor<Map<String, Object>> requests = org.mockito.ArgumentCaptor.captor();
    verify(client, times(2)).create(eq("gpt-6.2-sol"), requests.capture());
    var initial = json.valueToTree(requests.getAllValues().getFirst());
    assertThat(initial.path("reasoning").path("effort").asString()).isEqualTo("low");
    assertThat(initial.path("store").asBoolean()).isFalse();
    assertThat(initial.path("parallel_tool_calls").asBoolean()).isFalse();
    assertThat(initial.path("tools").toString())
        .contains("review_case", "review_policy", "analyze_evidence_image");
    assertThat(initial.has("reasoning_effort")).isFalse();
    var continued = json.valueToTree(requests.getAllValues().getLast()).path("input");
    assertThat(continued.toString()).contains("encrypted-test", "function_call_output", "call_1");
    verify(reviews)
        .review(
            eq("test1"),
            argThat(
                request ->
                    request.getExecutionContext().getRunId() == 11L
                        && request.getExecutionContext().getCaseId() == 7L),
            same(progress));
  }

  @Test
  void invalidFinalJsonProducesRecoverableFailureCode() {
    when(client.create(anyString(), anyMap()))
        .thenReturn(
            Map.of(
                "status",
                "completed",
                "output",
                List.of(
                    Map.of(
                        "type",
                        "message",
                        "content",
                        List.of(Map.of("type", "output_text", "text", "invalid json"))))));
    assertThatThrownBy(() -> agent.decide(state(), "Prompt", new ToolContext(Map.of())))
        .isInstanceOfSatisfying(
            com.teamrefund.gre.exception.OrchestratorExecutionException.class,
            error -> assertThat(error.getSafeErrorCode()).isEqualTo("AI_RESPONSE_INVALID"));
    verifyNoInteractions(reviews);
    verify(client).create(anyString(), anyMap());
  }

  @Test
  void rejectsUnknownToolsWithoutRunningAnyService() {
    when(client.create(anyString(), anyMap()))
        .thenReturn(
            response(
                """
      {"status":"completed","output":[{"type":"function_call","name":"send_email","call_id":"c","arguments":"{}"}]}
      """));
    assertThatThrownBy(() -> agent.decide(state(), "Prompt", new ToolContext(Map.of())))
        .isInstanceOf(IllegalArgumentException.class);
    verifyNoInteractions(reviews);
  }

  @Test
  void unwrapsToolCancellationInsteadOfTreatingItAsExecutionFailure() {
    when(reviews.review(eq("test1"), any(), any()))
        .thenThrow(new OrchestratorRunCancelledException(11));
    when(client.create(anyString(), anyMap()))
        .thenReturn(
            response(
                """
        {"status":"completed","output":[{"type":"function_call","name":"review_case","call_id":"c","arguments":"{}"}]}
        """));
    var context =
        new ToolContext(
            Map.of(
                CaseReviewTools.LOGIN_ID,
                "test1",
                CaseReviewTools.EXECUTION_CONTEXT,
                new AgentExecutionContext(11L, 7L, "case-review", "orchestrator")));
    assertThatThrownBy(() -> agent.decide(state(), "Prompt", context))
        .isInstanceOf(OrchestratorRunCancelledException.class);
    verify(client).create(anyString(), anyMap());
  }

  @Test
  void incompleteResponsesAreNotTreatedAsCompletedDecisions() {
    when(client.create(anyString(), anyMap()))
        .thenReturn(
            response(
                """
      {"status":"incomplete","output":[]}
      """));
    assertThatThrownBy(() -> agent.decide(state(), "Prompt", new ToolContext(Map.of())))
        .isInstanceOf(IllegalStateException.class);
    verifyNoInteractions(reviews);
  }

  @Test
  void doesNotRepeatCompletedToolsWhenNextModelRequestFails() {
    var review =
        new CaseReviewResult(
            7L,
            AgentResultStatus.COMPLETED,
            "Summary",
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            null);
    when(reviews.review(eq("test1"), any(), any())).thenReturn(review);
    var context =
        new ToolContext(
            Map.of(
                CaseReviewTools.LOGIN_ID,
                "test1",
                CaseReviewTools.EXECUTION_CONTEXT,
                new AgentExecutionContext(11L, 7L, "case-review", "orchestrator")));
    when(client.create(anyString(), anyMap()))
        .thenReturn(
            response(
                """
      {"status":"completed","output":[{"type":"function_call","name":"review_case","call_id":"c","arguments":"{}"}]}
      """))
        .thenThrow(new IllegalStateException("upstream failed after retries"));
    assertThatThrownBy(() -> agent.decide(state(), "Prompt", context))
        .isInstanceOf(IllegalStateException.class);
    verify(reviews).review(eq("test1"), any(), isNull());
  }
}
