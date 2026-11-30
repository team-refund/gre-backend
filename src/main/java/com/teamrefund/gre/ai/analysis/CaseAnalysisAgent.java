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
    // 공용 빌더를 복제해 사건 분석 전용 모델 설정이 다른 에이전트에 영향을 주지 않게 합니다.
    this.chatClient =
        builder.clone().defaultOptions(OpenAiChatOptions.builder().model(model)).build();
    this.jsonMapper = jsonMapper;
    // 역할과 출력 규칙은 Java 코드 대신 resources의 프롬프트에서 관리합니다.
    this.systemPrompt =
        new ClassPathResource("prompts/case-analysis/system.st")
            .getContentAsString(StandardCharsets.UTF_8);
  }

  @Override
  public CaseAnalysisResult analyze(CaseAnalysisSource source) {
    // 서비스에서 조회한 자료만 전달하고 모델 응답을 계약 객체로 변환합니다.
    // 모델 오류나 JSON 변환 오류는 호출 서비스가 실패 결과로 분류합니다.
    return chatClient
        .prompt()
        .system(systemPrompt)
        .user(jsonMapper.writeValueAsString(source))
        .call()
        .entity(CaseAnalysisResult.class);
  }
}
