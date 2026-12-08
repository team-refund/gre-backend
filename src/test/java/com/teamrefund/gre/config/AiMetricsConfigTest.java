package com.teamrefund.gre.config;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.observation.DefaultMeterObservationHandler;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import org.junit.jupiter.api.Test;

class AiMetricsConfigTest {
  @Test
  void separatesPolicyEmbeddingAndCommunityModelObservations() {
    var meters = new SimpleMeterRegistry();
    var registry = ObservationRegistry.create();
    registry
        .observationConfig()
        .observationFilter(new AiMetricsConfig().aiOperationScope())
        .observationHandler(new DefaultMeterObservationHandler(meters));

    Observation.createNotStarted(AiMetricsConfig.POLICY_SEARCH, registry)
        .observe(
            () ->
                Observation.createNotStarted("db.vector.client.operation", registry)
                    .observe(() -> completeModelCall(registry, "embedding")));
    Observation.createNotStarted(AiMetricsConfig.COMMUNITY_AI, registry)
        .observe(() -> completeModelCall(registry, "chat"));
    completeModelCall(registry, "chat");

    assertThat(
            meters
                .get("gen_ai.client.operation")
                .tags("gre.scope", "policy_rag", "gen_ai.operation.name", "embedding")
                .timer()
                .count())
        .isEqualTo(1);
    assertThat(
            meters
                .get("gen_ai.client.operation")
                .tags("gre.scope", "community", "gen_ai.operation.name", "chat")
                .timer()
                .count())
        .isEqualTo(1);
    assertThat(meters.get("gen_ai.client.operation").tag("gre.scope", "other").timer().count())
        .isEqualTo(1);
  }

  private void completeModelCall(ObservationRegistry registry, String operation) {
    Observation.createNotStarted("gen_ai.client.operation", registry)
        .lowCardinalityKeyValue("gen_ai.operation.name", operation)
        .observe(() -> {});
  }
}
