package com.teamrefund.gre.config;

import io.micrometer.common.KeyValue;
import io.micrometer.observation.ObservationFilter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class AiMetricsConfig {
  public static final String POLICY_SEARCH = "gre.policy.rag.search";
  public static final String COMMUNITY_AI = "gre.community.ai";

  @Bean
  ObservationFilter aiOperationScope() {
    return context -> {
      if (!"gen_ai.client.operation".equals(context.getName())) {
        return context;
      }
      var scope = "other";
      for (var parent = context.getParentObservation();
          parent != null;
          parent = parent.getContextView().getParentObservation()) {
        var name = parent.getContextView().getName();
        if (POLICY_SEARCH.equals(name)) {
          scope = "policy_rag";
          break;
        }
        if (COMMUNITY_AI.equals(name)) {
          scope = "community";
          break;
        }
      }
      return context.addLowCardinalityKeyValue(KeyValue.of("gre.scope", scope));
    };
  }
}
