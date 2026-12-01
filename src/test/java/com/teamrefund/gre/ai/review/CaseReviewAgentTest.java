package com.teamrefund.gre.ai.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.teamrefund.gre.ai.orchestrator.AgentResultStatus;
import com.teamrefund.gre.ai.orchestrator.CaseContext;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.json.JsonMapper;

/** 실제 ChatClient의 요청 구성과 응답 변환을 검증하고 외부 모델 호출만 대체합니다. */
class CaseReviewAgentTest {
  private static final String RESPONSE =
      """
      {"caseId":7,"status":"COMPLETED","summary":"반품 후 환불이 지연된 사건입니다.",
       "verifiedFacts":[{"field":"refundStatus","value":"환불 대기",
         "sourceType":"CASE","sourceId":"7","verified":false}],
       "reviewedMessageIds":[10],"reviewedEvidenceIds":[9],
       "missingInformation":["실제 환불 입금일"],"uncertainties":[],"safeErrorCode":null}
      """;
  private final ChatModel model = mock(ChatModel.class);
  private final JsonMapper jsonMapper = JsonMapper.builder().build();

  @BeforeEach
  void provideModelOptions() {
    when(model.getOptions())
        .thenReturn(
            OpenAiChatOptions.builder().model("model-default").reasoningEffort("none").build());
  }

  private CaseReviewSource source() {
    var context =
        new CaseContext(
            7L,
            "ANALYZING",
            "REFUND_DELAY",
            "상점",
            "example.com",
            "ORDER-1",
            null,
            129000L,
            "환불 요청",
            List.of(),
            List.of(9L),
            List.of(10L));
    return new CaseReviewSource(context, List.of(), List.of(), List.of(), List.of());
  }

  private void respond(String text) {
    when(model.call(any(Prompt.class)))
        .thenReturn(new ChatResponse(List.of(new Generation(new AssistantMessage(text)))));
  }

  private Prompt capturedPrompt() {
    var captured = ArgumentCaptor.forClass(Prompt.class);
    verify(model).call(captured.capture());
    return captured.getValue();
  }

  @ParameterizedTest
  @ValueSource(strings = {"gpt-5.4-mini", "gpt-5-mini"})
  void sendsConfiguredModel(String configuredModel) throws Exception {
    respond(RESPONSE);
    var agent = new CaseReviewAgent(ChatClient.builder(model), jsonMapper, configuredModel, "low");
    agent.review(source());
    assertThat(capturedPrompt().getOptions().getModel()).isEqualTo(configuredModel);
  }

  @Test
  void limitsTransientRequestRetriesToTwo() throws Exception {
    respond(RESPONSE);
    new CaseReviewAgent(ChatClient.builder(model), jsonMapper, "gpt-5.4-mini", "low")
        .review(source());
    var options = (OpenAiChatOptions) capturedPrompt().getOptions();
    assertThat(options.getMaxRetries()).isEqualTo(2);
    assertThat(options.getReasoningEffort()).isEqualTo("low");
  }

  @Test
  void sendsResourcePromptAndSerializedSource() throws Exception {
    respond(RESPONSE);
    var source = source();
    new CaseReviewAgent(ChatClient.builder(model), jsonMapper, "gpt-5.4-mini", "low")
        .review(source);
    var prompt = capturedPrompt();
    var expectedSystem =
        new ClassPathResource("prompts/case-review/system.st")
            .getContentAsString(StandardCharsets.UTF_8);
    assertThat(prompt.getSystemMessage().getText()).isEqualTo(expectedSystem);
    // ChatClient가 구조화 응답 스키마를 사용자 메시지 뒤에 추가할 수 있습니다.
    assertThat(prompt.getUserMessage().getText()).contains(jsonMapper.writeValueAsString(source));
  }

  @Test
  void convertsStructuredResponseWithLongIdsAndKoreanText() throws Exception {
    respond(RESPONSE);
    var agent = new CaseReviewAgent(ChatClient.builder(model), jsonMapper, "gpt-5.4-mini", "low");
    var result = agent.review(source());
    assertThat(result.getCaseId()).isEqualTo(7L);
    assertThat(result.getStatus()).isEqualTo(AgentResultStatus.COMPLETED);
    assertThat(result.getSummary()).isEqualTo("반품 후 환불이 지연된 사건입니다.");
    assertThat(result.getReviewedMessageIds()).containsExactly(10L);
    assertThat(result.getReviewedEvidenceIds()).containsExactly(9L);
    assertThat(result.getVerifiedFacts().getFirst().getSourceId()).isEqualTo("7");
    assertThat(result.getMissingInformation()).containsExactly("실제 환불 입금일");
  }

  @Test
  void leavesSharedBuilderOptionsUnchanged() throws Exception {
    respond(RESPONSE);
    var builder =
        ChatClient.builder(model)
            .defaultOptions(OpenAiChatOptions.builder().model("baseline-model"));
    new CaseReviewAgent(builder, jsonMapper, "gpt-5.4-mini", "low");
    builder.build().prompt().user("baseline").call().content();
    assertThat(capturedPrompt().getOptions().getModel()).isEqualTo("baseline-model");
  }

  @Test
  void propagatesModelFailureToService() throws Exception {
    var failure = new IllegalStateException("Model unavailable");
    when(model.call(any(Prompt.class))).thenThrow(failure);
    var agent = new CaseReviewAgent(ChatClient.builder(model), jsonMapper, "gpt-5.4-mini", "low");
    assertThatThrownBy(() -> agent.review(source())).isSameAs(failure);
  }

  @Test
  void correctsInvalidOutputOnce() throws Exception {
    when(model.call(any(Prompt.class)))
        .thenReturn(
            new ChatResponse(List.of(new Generation(new AssistantMessage("invalid json")))),
            new ChatResponse(List.of(new Generation(new AssistantMessage(RESPONSE)))));
    var agent = new CaseReviewAgent(ChatClient.builder(model), jsonMapper, "gpt-5.4-mini", "low");

    assertThat(agent.review(source()).getCaseId()).isEqualTo(7L);

    var prompts = ArgumentCaptor.forClass(Prompt.class);
    verify(model, times(2)).call(prompts.capture());
    assertThat(prompts.getAllValues().get(1).getUserMessage().getText())
        .contains("Output JSON validation failed");
  }

  @Test
  void correctsSchemaMismatchOnce() throws Exception {
    when(model.call(any(Prompt.class)))
        .thenReturn(
            new ChatResponse(
                List.of(
                    new Generation(
                        new AssistantMessage(RESPONSE.replace("\"caseId\":7", "\"caseId\":{}"))))),
            new ChatResponse(List.of(new Generation(new AssistantMessage(RESPONSE)))));
    var agent = new CaseReviewAgent(ChatClient.builder(model), jsonMapper, "gpt-5.4-mini", "low");

    assertThat(agent.review(source()).getCaseId()).isEqualTo(7L);
    verify(model, times(2)).call(any(Prompt.class));
  }

  @Test
  void rejectsNonJsonResponse() throws Exception {
    respond("not a structured response");
    var agent = new CaseReviewAgent(ChatClient.builder(model), jsonMapper, "gpt-5.4-mini", "low");
    assertThatThrownBy(() -> agent.review(source())).isInstanceOf(RuntimeException.class);
    verify(model, times(2)).call(any(Prompt.class));
  }
}
