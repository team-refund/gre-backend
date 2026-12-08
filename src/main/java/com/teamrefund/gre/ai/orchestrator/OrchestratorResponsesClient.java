package com.teamrefund.gre.ai.orchestrator;

import com.openai.client.OpenAIClient;
import com.openai.core.JsonValue;
import com.openai.core.ObjectMappers;
import com.openai.models.responses.ResponseCreateParams;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.springframework.ai.openai.setup.OpenAiSetup;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** 지휘자 전용 Responses API 호출입니다. SDK가 일시적인 요청 오류만 최대 두 번 재시도합니다. */
@Component
public class OrchestratorResponsesClient {
  private static final Duration REQUEST_TIMEOUT = Duration.ofMinutes(2);
  private static final int MAX_REQUEST_RETRIES = 2;
  private final OpenAIClient client;
  private final JsonMapper json;
  private final ObservationRegistry observations;

  public OrchestratorResponsesClient(
      @Value("${spring.ai.openai.api-key}") String apiKey,
      @Value("${spring.ai.openai.base-url}") String baseUrl,
      JsonMapper json,
      ObservationRegistry observations) {
    var normalized = baseUrl.replaceAll("/+$", "");
    this.client =
        OpenAiSetup.setupSyncClient(
            normalized.endsWith("/v1") ? normalized : normalized + "/v1",
            apiKey,
            null,
            null,
            null,
            null,
            false,
            false,
            null,
            REQUEST_TIMEOUT,
            MAX_REQUEST_RETRIES,
            null,
            null,
            ObservationRegistry.NOOP,
            null,
            List.of());
    this.json = json;
    this.observations = observations;
  }

  public Map<String, Object> create(String model, Map<String, Object> body) {
    var builder = ResponseCreateParams.builder().model(model);
    body.forEach((key, value) -> builder.putAdditionalBodyProperty(key, JsonValue.from(value)));
    var params = builder.build();
    var response =
        Observation.createNotStarted("gre.openai.responses", observations)
            .observe(() -> client.responses().create(params));
    try {
      // SDK의 Jackson 2 모델은 SDK 매퍼로 직렬화한 뒤 애플리케이션의 Jackson 3으로 읽습니다.
      return json.readValue(
          ObjectMappers.jsonMapper().writeValueAsString(response),
          new TypeReference<Map<String, Object>>() {});
    } catch (com.fasterxml.jackson.core.JsonProcessingException exception) {
      throw new IllegalStateException("Could not read orchestrator response", exception);
    }
  }
}
