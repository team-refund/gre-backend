package com.teamrefund.gre.controller.email;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.teamrefund.gre.ai.EmailDraftAgent;
import com.teamrefund.gre.ai.email.EmailDraftRequest;
import com.teamrefund.gre.ai.email.EmailDraftResult;
import com.teamrefund.gre.ai.orchestrator.AgentResultStatus;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.json.JsonMapper;

class EmailDraftPreviewControllerTest {
  @Test
  void generationAndRevisionReturnCompletedNdjsonEvents() throws Exception {
    var agent = mock(EmailDraftAgent.class);
    var request = mock(EmailDraftRequest.class);
    when(agent.createEmailDraftRequest(
            any(),
            eq("email-draft"),
            isNull(),
            eq("REFUND_REQUEST"),
            eq("support@example.com"),
            eq("en"),
            eq(List.of())))
        .thenReturn(request);
    var draft =
        new EmailDraftResult(
            1L,
            AgentResultStatus.COMPLETED,
            "REFUND_REQUEST",
            "support@example.com",
            "환불 요청",
            "안녕하세요.\n환불을 요청합니다.",
            List.of(),
            "요약",
            List.of(),
            null);
    when(agent.run(request)).thenReturn(draft);
    when(agent.revise(request, "제목", "본문", "수정해줘")).thenReturn(draft);
    var mapper = JsonMapper.builder().build();
    var mvc =
        MockMvcBuilders.standaloneSetup(new EmailDraftPreviewController(agent, mapper)).build();

    var endpoint = "/api/email-drafts/preview";
    for (var previewRequest :
        List.of(
            post(endpoint),
            post(endpoint)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {"currentSubject":"제목","currentBody":"본문","instructions":"수정해줘"}
                    """))) {
      var response =
          mvc.perform(previewRequest.accept(MediaType.APPLICATION_NDJSON))
              .andExpect(status().isOk())
              .andExpect(content().contentType(MediaType.APPLICATION_NDJSON))
              .andReturn()
              .getResponse();
      String line = response.getContentAsString(StandardCharsets.UTF_8);
      assertThat(line).endsWith("\n");
      assertThat(line.lines().count()).isEqualTo(1);
      var event = mapper.readTree(line);
      assertThat(event.path("type").asString()).isEqualTo("completed");
      assertThat(event.path("draft").path("subject").asString()).isEqualTo("환불 요청");
      assertThat(event.path("draft").path("body").asString()).isEqualTo(draft.getBody());
    }
  }
}
