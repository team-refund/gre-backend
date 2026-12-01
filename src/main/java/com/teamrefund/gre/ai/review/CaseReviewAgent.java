package com.teamrefund.gre.ai.review;

import com.teamrefund.gre.exception.OrchestratorExecutionException;
import com.teamrefund.gre.exception.OrchestratorFailure;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.StructuredOutputValidationAdvisor;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.util.json.schema.JsonSchemaGenerator;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** 사건 자료를 구조화된 분석 결과로 변환합니다. 외부 호출 중 DB 트랜잭션을 유지하지 않습니다. */
@Component
public class CaseReviewAgent implements CaseReviewModel {
  private final ChatClient chatClient;
  private final JsonMapper jsonMapper;
  private final String systemPrompt;

  public CaseReviewAgent(
      ChatClient.Builder builder,
      JsonMapper jsonMapper,
      @Value("${gre.case-review.model}") String model,
      @Value("${gre.case-review.reasoning-effort}") String reasoningEffort)
      throws IOException {
    var outputSchema =
        (ObjectNode)
            jsonMapper.readTree(JsonSchemaGenerator.generateForType(CaseReviewResult.class));
    // 성공 응답은 오류 코드가 null입니다. 생성된 스키마에도 같은 계약을 반영합니다.
    ((ObjectNode) outputSchema.path("properties").path("safeErrorCode"))
        .putArray("type")
        .add("string")
        .add("null");
    // 공용 빌더를 복제해 사건 검토 전용 모델 설정이 다른 에이전트에 영향을 주지 않게 합니다.
    // SDK가 연결 오류·408·409·429·5xx를 대기 후 재시도합니다. 최초 요청 포함 최대 3회입니다.
    // 결과 검증과 DB 저장은 이 범위 밖에 두어 도구의 전체 실행을 중복하지 않습니다.
    this.chatClient =
        builder
            .clone()
            // JSON 형식·스키마 오류만 한 번 교정하고 사건·출처 검증은 서비스에서 수행합니다.
            .defaultAdvisors(
                StructuredOutputValidationAdvisor.builder()
                    .outputJsonSchema(jsonMapper.writeValueAsString(outputSchema))
                    .maxRepeatAttempts(1)
                    .build())
            .defaultOptions(
                OpenAiChatOptions.builder()
                    .model(model)
                    .reasoningEffort(reasoningEffort)
                    .maxRetries(2))
            .build();
    this.jsonMapper = jsonMapper;
    // 역할과 출력 규칙은 Java 코드 대신 resources의 프롬프트에서 관리합니다.
    this.systemPrompt =
        new ClassPathResource("prompts/case-review/system.st")
            .getContentAsString(StandardCharsets.UTF_8);
  }

  @Override
  public CaseReviewResult review(CaseReviewSource source) {
    // 서비스에서 조회한 자료만 전달하고 모델 응답을 계약 객체로 변환합니다.
    // 형식 교정 후에도 남은 오류는 호출 서비스가 실패 결과로 분류합니다.
    try {
      return chatClient
          .prompt()
          .system(systemPrompt)
          .user(jsonMapper.writeValueAsString(source))
          .call()
          .entity(CaseReviewResult.class);
    } catch (JacksonException exception) {
      throw new OrchestratorExecutionException(OrchestratorFailure.AI_RESPONSE_INVALID, exception);
    }
  }
}
