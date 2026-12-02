package com.teamrefund.gre.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import com.teamrefund.gre.ai.email.EmailDraftRequest;
import com.teamrefund.gre.ai.orchestrator.AgentExecutionContext;
import com.teamrefund.gre.ai.orchestrator.AgentResultStatus;
import com.teamrefund.gre.ai.orchestrator.CaseContext;
import com.teamrefund.gre.ai.review.CaseReviewResult;
import com.teamrefund.gre.tool.email.EmailDraftGenerationTool;
import com.teamrefund.gre.tool.email.EmailDraftGenerationTool.DraftGeneration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ToolContext;
import tools.jackson.databind.json.JsonMapper;

class EmailDraftGenerationTest {
  @Test
  void includesReviewSummaryAndSellerStatementEvenWithoutVerifiedFacts() throws Exception {
    var builder = mock(ChatClient.Builder.class);
    var client = mock(ChatClient.class);
    var modelRequest = mock(ChatClient.ChatClientRequestSpec.class, RETURNS_SELF);
    var response = mock(ChatClient.CallResponseSpec.class);
    when(builder.build()).thenReturn(client);
    when(client.prompt()).thenReturn(modelRequest);
    when(modelRequest.call()).thenReturn(response);
    when(response.content())
        .thenReturn(
            """
            {"subject":"Photos requested","body":"Thank you for your reply.","summary":"Reply",
             "missingInformation":[]}
            """);
    var json = JsonMapper.builder().build();
    var tool = new EmailDraftGenerationTool(builder, json);
    var caseContext = mock(CaseContext.class);
    var fact =
        new CaseContext.VerifiedFact(
            "sellerRequest", "Please send full and close-up photos", "EMAIL", "51", false);
    var review =
        new CaseReviewResult(
            33L,
            AgentResultStatus.COMPLETED,
            "Seller requested photos and will review them",
            List.of(fact),
            List.of(51L),
            List.of(9L),
            List.of(),
            List.of("Refund not confirmed"),
            null);
    var request =
        new EmailDraftRequest(
            new AgentExecutionContext(70L, 33L, "email-draft", "orchestrator"),
            caseContext,
            review,
            null,
            "ADDITIONAL_INFORMATION",
            "seller@example.test",
            "en",
            List.of(9L));

    var draft = tool.generate(new ToolContext(new DraftGeneration(request).context()));

    var argument = ArgumentCaptor.forClass(String.class);
    verify(modelRequest).user(argument.capture());
    var payload = json.readTree(argument.getValue().split("\n\n", 2)[0]);
    assertThat(payload.path("caseAnalysisResult").path("summary").asString())
        .isEqualTo(review.getSummary());
    var statement = payload.path("caseAnalysisResult").path("facts").get(0);
    assertThat(statement.path("sourceType").asString()).isEqualTo("EMAIL");
    assertThat(statement.path("value").asString()).isEqualTo(fact.getValue());
    assertThat(statement.path("verified").asBoolean()).isFalse();
    assertThat(payload.path("attachmentCount").asInt()).isEqualTo(1);
    assertThat(draft.getAttachmentEvidenceIds()).containsExactly(9L);
  }
}
