package com.teamrefund.gre.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.RETURNS_SELF;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.teamrefund.gre.ai.email.EmailDraftRequest;
import com.teamrefund.gre.tool.email.EmailDraftGenerationTool;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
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

    var result = agent.revise(draftContext(), "주문 건에 대한 환불 요청", body, "제목만 줄여줘");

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

    var result = agent.revise(draftContext(), "기존 제목", "기존 본문", "안녕하세요");

    assertThat(result.getSubject()).isEqualTo("기존 제목");
    assertThat(result.getBody()).isEqualTo("기존 본문");
  }

  private static EmailDraftAgent agentReturning(String response) throws Exception {
    var builder = mock(ChatClient.Builder.class);
    var client = mock(ChatClient.class);
    var request = mock(ChatClient.ChatClientRequestSpec.class, RETURNS_SELF);
    var call = mock(ChatClient.CallResponseSpec.class);
    when(builder.build()).thenReturn(client);
    when(client.prompt()).thenReturn(request);
    when(request.call()).thenReturn(call);
    when(call.content()).thenReturn(response);
    return new EmailDraftAgent(
        builder, mock(EmailDraftGenerationTool.class), JsonMapper.builder().build());
  }

  private static EmailDraftRequest draftContext() {
    var context = mock(EmailDraftRequest.class, RETURNS_DEEP_STUBS);
    when(context.getExecutionContext().getCaseId()).thenReturn(1L);
    return context;
  }
}
