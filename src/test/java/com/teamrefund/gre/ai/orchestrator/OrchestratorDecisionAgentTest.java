package com.teamrefund.gre.ai.orchestrator;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.teamrefund.gre.ai.review.CaseReviewResult;
import com.teamrefund.gre.exception.AgentException;
import com.teamrefund.gre.exception.OrchestratorRunCancelledException;
import com.teamrefund.gre.service.image.ImageAnalysisService;
import com.teamrefund.gre.service.orchestrator.policy.OrchestratorPolicyService;
import com.teamrefund.gre.service.review.CaseReviewService;
import com.teamrefund.gre.tool.image.ImageAnalysisTools;
import com.teamrefund.gre.tool.policy.PolicyReviewTools;
import com.teamrefund.gre.tool.review.CaseReviewTools;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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
    var context = context(check, null, null);
    assertThatThrownBy(() -> agent.decide(state(), "Prompt", context))
        .isInstanceOf(OrchestratorRunCancelledException.class);
    verifyNoInteractions(reviews);
    verify(client).create(anyString(), anyMap());
  }

  private final JsonMapper json = JsonMapper.builder().build();
  private final OrchestratorResponsesClient client = mock(OrchestratorResponsesClient.class);
  private final CaseReviewService reviews = mock(CaseReviewService.class);
  private final ImageAnalysisService images = mock(ImageAnalysisService.class);
  private final OrchestratorDecisionAgent agent =
      new OrchestratorDecisionAgent(
          client,
          json,
          new CaseReviewTools(reviews),
          new PolicyReviewTools(mock(OrchestratorPolicyService.class)),
          new ImageAnalysisTools(images),
          "gpt-6.2-sol",
          "low");

  private Map<String, Object> response(String text) {
    return json.readValue(
        text, new tools.jackson.core.type.TypeReference<Map<String, Object>>() {});
  }

  private OrchestratorState state() {
    return new OrchestratorState(11, "CASE_CREATED", null, List.of());
  }

  private ToolContext context(
      Runnable cancellation,
      Consumer<AgentStepResult> progress,
      Consumer<CaseReviewResult> result) {
    return new OrchestratorToolContext(
            "test1",
            state(),
            new AgentExecutionContext(11L, 7L, "case-review", "orchestrator"),
            cancellation,
            progress,
            result)
        .toToolContext();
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
    var steps = new ArrayList<AgentStepResult>();
    Consumer<AgentStepResult> progress = steps::add;
    Consumer<CaseReviewResult> result = received::set;
    var context = context(null, progress, result);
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
    assertThat(steps)
        .extracting(AgentStepResult::getStatus)
        .containsExactly("PROCESSING", "COMPLETED", "PROCESSING", "COMPLETED");
    assertThat(steps).allMatch(step -> "지휘자 판단".equals(step.getLabel()));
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
    assertThatThrownBy(() -> agent.decide(state(), "Prompt", context(null, null, null)))
        .isInstanceOfSatisfying(
            com.teamrefund.gre.exception.AgentException.class,
            error -> assertThat(error.getSafeErrorCode()).isEqualTo("AI_RESPONSE_INVALID"));
    verifyNoInteractions(reviews);
    verify(client).create(anyString(), anyMap());
  }

  @ParameterizedTest
  @CsvSource({"'{', arguments, INVALID_JSON", "'[]', arguments, JSON_OBJECT_REQUIRED"})
  void returnsInvalidArgumentsWithoutExecutingTool(String arguments, String field, String reason) {
    when(client.create(anyString(), anyMap()))
        .thenReturn(
            Map.of(
                "status",
                "completed",
                "output",
                List.of(
                    Map.of(
                        "type",
                        "function_call",
                        "name",
                        ImageAnalysisTools.TOOL_NAME,
                        "call_id",
                        "invalid",
                        "arguments",
                        arguments))),
            response(decisionOutput()));

    agent.decide(state(), "Prompt", context(null, null, null));

    verifyNoInteractions(images);
    var request = org.mockito.ArgumentCaptor.forClass(Map.class);
    verify(client, times(2)).create(anyString(), request.capture());
    var continued = json.valueToTree(request.getValue());
    var input = continued.path("input");
    var output = json.readTree(input.get(input.size() - 1).path("output").asString());
    assertThat(output.path("safeErrorCode").asString()).isEqualTo("INVALID_REQUEST");
    assertThat(output.path("field").asString()).isEqualTo(field);
    assertThat(output.path("reason").asString()).isEqualTo(reason);
    assertThat(output.path("remainingRetries").asInt()).isZero();
  }

  @ParameterizedTest
  @CsvSource({"{}", "'{\"call_id\":\" \"}'", "'{\"call_id\":17}'"})
  void rejectsInvalidCallIdBeforeExecutingTool(String fields) {
    var call = new java.util.HashMap<>(response(fields));
    call.put("type", "function_call");
    call.put("name", "review_case");
    call.put("arguments", "{}");
    when(client.create(anyString(), anyMap()))
        .thenReturn(Map.of("status", "completed", "output", List.of(call)));

    assertThatThrownBy(() -> agent.decide(state(), "Prompt", context(null, null, null)))
        .isInstanceOfSatisfying(
            AgentException.class,
            failure -> assertThat(failure.getSafeErrorCode()).isEqualTo("AI_RESPONSE_INVALID"));
    verifyNoInteractions(reviews);
  }

  @Test
  void rejectsUnknownToolsWithoutRunningAnyService() {
    when(client.create(anyString(), anyMap()))
        .thenReturn(
            response(
                """
      {"status":"completed","output":[{"type":"function_call","name":"send_email","call_id":"c","arguments":"{}"}]}
      """));
    assertThatThrownBy(() -> agent.decide(state(), "Prompt", context(null, null, null)))
        .isInstanceOfSatisfying(
            AgentException.class,
            failure -> assertThat(failure.getSafeErrorCode()).isEqualTo("AI_RESPONSE_INVALID"));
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
    var context = context(null, null, null);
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
    assertThatThrownBy(() -> agent.decide(state(), "Prompt", context(null, null, null)))
        .isInstanceOfSatisfying(
            AgentException.class,
            failure -> assertThat(failure.getSafeErrorCode()).isEqualTo("AI_RESPONSE_INVALID"));
    verifyNoInteractions(reviews);
  }

  @Test
  void allowsOnlyTwoModelDirectedRetriesAcrossDifferentCallIds() {
    var failed =
        new CaseReviewResult(
            7L,
            AgentResultStatus.FAILED,
            "Temporary",
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            "AI_REQUEST_FAILED");
    when(reviews.review(eq("test1"), any(), any())).thenReturn(failed);
    var requests = org.mockito.ArgumentCaptor.<Map<String, Object>>captor();
    when(client.create(anyString(), anyMap()))
        .thenReturn(
            reviewCall("initial"),
            reviewCall("retry-1"),
            reviewCall("retry-2"),
            reviewCall("blocked"),
            response(decisionOutput()));

    agent.decide(state(), "Prompt", context(null, null, null));

    verify(reviews, times(3)).review(eq("test1"), any(), any());
    verify(client, times(5)).create(anyString(), requests.capture());
    var input = json.valueToTree(requests.getValue().get("input"));
    var blocked = input.get(input.size() - 1);
    assertThat(blocked.path("call_id").asString()).isEqualTo("blocked");
    assertThat(blocked.path("output").asString()).contains("\"remainingRetries\":0");
  }

  @Test
  void switchesToJudgmentOnlyWhenTerminalToolCallsRepeat() {
    var failed =
        new CaseReviewResult(
            7L,
            AgentResultStatus.FAILED,
            "Invalid response",
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            "AI_RESPONSE_INVALID");
    when(reviews.review(eq("test1"), any(), any())).thenReturn(failed);
    var requests = org.mockito.ArgumentCaptor.<Map<String, Object>>captor();
    when(client.create(anyString(), anyMap()))
        .thenReturn(
            reviewCall("initial"),
            reviewCall("blocked-1"),
            reviewCall("blocked-2"),
            response(decisionOutput()));

    agent.decide(state(), "Prompt", context(null, null, null));

    verify(reviews).review(eq("test1"), any(), any());
    verify(client, times(4)).create(anyString(), requests.capture());
    assertThat((List<?>) requests.getValue().get("tools")).isEmpty();
  }

  private Map<String, Object> reviewCall(String callId) {
    return Map.of(
        "status",
        "completed",
        "output",
        List.of(
            Map.of(
                "type",
                "function_call",
                "name",
                "review_case",
                "call_id",
                callId,
                "arguments",
                "{}")));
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
    var context = context(null, null, null);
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
