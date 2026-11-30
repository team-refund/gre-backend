package com.teamrefund.gre.ai.orchestrator;

import com.teamrefund.gre.tool.analysis.CaseAnalysisTools;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** 사건 분석 후 다음 행동만 제안합니다. 실제 변경 권한은 서비스에서 검증합니다. */
@Component
public class OrchestratorDecisionAgent implements OrchestratorDecisionModel {
  private final ChatClient client;
  private final JsonMapper jsonMapper;
  private final CaseAnalysisTools analysisTools;

  public OrchestratorDecisionAgent(
      ChatClient.Builder builder,
      JsonMapper jsonMapper,
      CaseAnalysisTools analysisTools,
      @Value("${gre.orchestrator.model}") String model) {
    this.client = builder.clone().defaultOptions(OpenAiChatOptions.builder().model(model)).build();
    this.jsonMapper = jsonMapper;
    this.analysisTools = analysisTools;
  }

  @Override
  public OrchestratorDecision decide(
      OrchestratorState state, String systemPrompt, ToolContext toolContext) {
    return client
        .prompt()
        .system(systemPrompt)
        .user(jsonMapper.writeValueAsString(state))
        .tools(analysisTools)
        .toolContext(toolContext.getContext())
        .call()
        .entity(OrchestratorDecision.class);
  }
}
