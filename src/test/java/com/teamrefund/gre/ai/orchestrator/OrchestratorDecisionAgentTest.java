package com.teamrefund.gre.ai.orchestrator;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.teamrefund.gre.ai.analysis.CaseAnalysisResult;
import com.teamrefund.gre.service.analysis.CaseAnalysisService;
import com.teamrefund.gre.tool.analysis.CaseAnalysisTools;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.openai.OpenAiChatOptions;
import tools.jackson.databind.json.JsonMapper;

class OrchestratorDecisionAgentTest {
  @Test
  void registersAnalysisAsToolAndPassesServerScopeToModelSelectedCall() {
    var model = mock(ChatModel.class);
    when(model.getOptions()).thenReturn(OpenAiChatOptions.builder().model("default").build());
    var service = mock(CaseAnalysisService.class);
    var analysis =
        new CaseAnalysisResult(
            7L,
            AgentResultStatus.COMPLETED,
            "Summary",
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            null);
    when(service.analyze(eq("test1"), any(), any())).thenReturn(analysis);
    var received = new AtomicReference<CaseAnalysisResult>();
    CaseAnalysisTools.Progress progress = step -> {};
    CaseAnalysisTools.ResultConsumer consumer = received::set;
    var context =
        new ToolContext(
            Map.of(
                CaseAnalysisTools.LOGIN_ID,
                "test1",
                CaseAnalysisTools.EXECUTION_CONTEXT,
                new AgentExecutionContext(11L, 7L, "analysis", null),
                CaseAnalysisTools.PROGRESS,
                progress,
                CaseAnalysisTools.RESULT,
                consumer));
    when(model.call(any(Prompt.class)))
        .thenAnswer(
            call -> {
              Prompt prompt = call.getArgument(0);
              assertThat(prompt.getOptions().getModel()).isEqualTo("gpt-5.4-mini");
              var options = (ToolCallingChatOptions) prompt.getOptions();
              var tool =
                  options.getToolCallbacks().stream()
                      .filter(item -> item.getToolDefinition().name().equals("analyze_case"))
                      .findFirst()
                      .orElseThrow();
              tool.call("{}", new ToolContext(options.getToolContext()));
              return new ChatResponse(
                  List.of(
                      new Generation(
                          new AssistantMessage(
                              "{\"nextAction\":\"FINISH_RUN\",\"reason\":\"Reviewed\",\"supportingEvidenceIds\":[],\"requiredInformation\":[],\"draftPurpose\":null}"))));
            });
    var agent =
        new OrchestratorDecisionAgent(
            ChatClient.builder(model),
            JsonMapper.builder().build(),
            new CaseAnalysisTools(service),
            "gpt-5.4-mini");
    verifyNoInteractions(service);
    var state =
        new OrchestratorState(
            11,
            "CASE_CREATED",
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
                List.of()),
            List.of());
    assertThat(agent.decide(state, "Prompt", context).getNextAction())
        .isEqualTo(NextAction.FINISH_RUN);
    assertThat(received.get()).isSameAs(analysis);
    verify(service)
        .analyze(
            eq("test1"),
            argThat(
                request ->
                    request.getExecutionContext().getRunId() == 11L
                        && request.getExecutionContext().getCaseId() == 7L),
            same(progress));
  }
}
