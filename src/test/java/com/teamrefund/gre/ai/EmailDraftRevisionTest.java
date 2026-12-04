package com.teamrefund.gre.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.RETURNS_SELF;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.teamrefund.gre.ai.email.EmailDraftRequest;
import com.teamrefund.gre.ai.policy.PolicyReviewResult;
import com.teamrefund.gre.ai.policy.PolicySearchStatus;
import com.teamrefund.gre.tool.email.EmailDraftGenerationTool;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import reactor.core.publisher.Flux;
import tools.jackson.databind.json.JsonMapper;

class EmailDraftRevisionTest {
  @Test
  void titleRevisionPreservesTheOriginalBody() throws Exception {
    var agent =
        agentReturning(
            """
            {
              "summary": "제목을 줄였습니다.",
              "subjectReplacement": "환불 요청",
              "bodyReplacement": "",
              "missingInformation": [],
              "clarificationRequired": false
            }
            """);
    String body = "안녕하세요.\n\n주문 건의 환불을 요청합니다.\n";

    var result =
        agent.reviseStream(draftContext(), "주문 건에 대한 환불 요청", body, "제목만 줄여줘").blockLast().result();

    assertThat(result.getSubject()).isEqualTo("환불 요청");
    assertThat(result.getBody()).isEqualTo(body);
  }

  @Test
  void clarificationPreservesBothFields() throws Exception {
    var agent =
        agentReturning(
            """
            {
              "summary": "",
              "subjectReplacement": "바뀐 제목",
              "bodyReplacement": "바뀐 본문",
              "missingInformation": [],
              "clarificationRequired": true
            }
            """);

    var result = agent.reviseStream(draftContext(), "기존 제목", "기존 본문", "안녕하세요").blockLast().result();

    assertThat(result.getSubject()).isEqualTo("기존 제목");
    assertThat(result.getBody()).isEqualTo("기존 본문");
  }

  @Test
  void reviseStreamEmitsSummaryDeltasBeforeFinalResult() throws Exception {
    var agent =
        agentStreaming(
            "{\"sum",
            "mary\": \"제목을 ",
            "줄였\\n습니다.\", ",
            "\"subjectReplacement\": \"환불 요청\", ",
            "\"bodyReplacement\": \"\", ",
            "\"missingInformation\": [], ",
            "\"clarificationRequired\": false}");

    var events =
        agent.reviseStream(draftContext(), "기존 제목", "기존 본문", "제목만 줄여줘").collectList().block();

    assertThat(events).isNotNull();
    var streamedSummary =
        events.stream()
            .filter(event -> event.delta() != null)
            .map(EmailDraftAgent.RevisionStreamEvent::delta)
            .reduce("", String::concat);
    var finalResult = events.getLast().result();
    assertThat(streamedSummary).isEqualTo("제목을 줄였\n습니다.");
    assertThat(finalResult).isNotNull();
    assertThat(finalResult.getSubject()).isEqualTo("환불 요청");
    assertThat(finalResult.getBody()).isEqualTo("기존 본문");
  }

  @Test
  void revisionPromptIncludesTheProvidedPolicyReview() throws Exception {
    var prompt = new AtomicReference<String>();
    var agent =
        agentStreaming(
            prompt,
            """
        {"summary":"수정 없음","subjectReplacement":"","bodyReplacement":"",
         "missingInformation":[],"clarificationRequired":false}
        """);
    var context = draftContext();
    when(context.getPolicyReviewResult())
        .thenReturn(
            new PolicyReviewResult(
                1L,
                2L,
                PolicySearchStatus.EVIDENCE_SUFFICIENT,
                "saved policy review",
                List.of(),
                List.of(),
                null,
                List.of()));

    var result = agent.reviseStream(context, "subject", "body", "정책을 확인해 주세요").blockLast().result();

    assertThat(prompt.get()).contains("policyReviewResult", "saved policy review");
    assertThat(result.getBody()).isEqualTo("body");
  }

  @Test
  void promptSerializationFailureIsEmittedByRevisionStream() throws Exception {
    var failure = new IllegalStateException("Cannot serialize revision prompt");
    var jsonMapper = mock(JsonMapper.class);
    when(jsonMapper.writeValueAsString(any())).thenThrow(failure);
    var builder = mock(ChatClient.Builder.class);
    when(builder.build()).thenReturn(mock(ChatClient.class));
    var agent = new EmailDraftAgent(builder, mock(EmailDraftGenerationTool.class), jsonMapper);

    var stream = agent.reviseStream(draftContext(), "subject", "body", "revise");

    assertThatThrownBy(stream::blockLast).isSameAs(failure);
  }

  private static EmailDraftAgent agentReturning(String response) throws Exception {
    return agentStreaming(response);
  }

  private static EmailDraftAgent agentStreaming(String... chunks) throws Exception {
    return agentStreaming(new AtomicReference<>(), chunks);
  }

  private static EmailDraftAgent agentStreaming(AtomicReference<String> prompt, String... chunks)
      throws Exception {
    var builder = mock(ChatClient.Builder.class);
    var client = mock(ChatClient.class);
    var request = mock(ChatClient.ChatClientRequestSpec.class, RETURNS_SELF);
    var stream = mock(ChatClient.StreamResponseSpec.class);
    when(builder.build()).thenReturn(client);
    when(client.prompt()).thenReturn(request);
    when(request.user(org.mockito.ArgumentMatchers.anyString()))
        .thenAnswer(
            invocation -> {
              prompt.set(invocation.getArgument(0));
              return request;
            });
    when(request.stream()).thenReturn(stream);
    when(stream.content()).thenReturn(Flux.fromArray(chunks));
    return new EmailDraftAgent(
        builder, mock(EmailDraftGenerationTool.class), JsonMapper.builder().build());
  }

  private static EmailDraftRequest draftContext() {
    var context = mock(EmailDraftRequest.class, RETURNS_DEEP_STUBS);
    when(context.getExecutionContext().getCaseId()).thenReturn(1L);
    when(context.getPolicyReviewResult()).thenReturn(null);
    return context;
  }
}
