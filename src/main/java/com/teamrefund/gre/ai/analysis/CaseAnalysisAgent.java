package com.teamrefund.gre.ai.analysis;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** 사건 자료를 구조화된 분석 결과로 변환합니다. 외부 호출 중 DB 트랜잭션을 유지하지 않습니다. */
@Component
public class CaseAnalysisAgent implements CaseAnalysisModel {
  private final ChatClient chatClient;
  private final JsonMapper jsonMapper;
  private final String systemPrompt;

  public CaseAnalysisAgent(
      ChatClient.Builder builder,
      JsonMapper jsonMapper,
      @Value("${gre.case-analysis.model}") String model)
      throws IOException {
    this.chatClient =
        builder.clone().defaultOptions(OpenAiChatOptions.builder().model(model)).build();
    this.jsonMapper = jsonMapper;
    this.systemPrompt =
        new ClassPathResource("prompts/case-analysis/system.st")
            .getContentAsString(StandardCharsets.UTF_8);
  }

  @Override
  public CaseAnalysisResult analyze(CaseAnalysisSource source) {
    return chatClient
        .prompt()
        .system(systemPrompt)
        .user(jsonMapper.writeValueAsString(source))
        .call()
        .entity(CaseAnalysisResult.class);
  }
}
