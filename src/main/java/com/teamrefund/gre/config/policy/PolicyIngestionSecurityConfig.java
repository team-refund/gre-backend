package com.teamrefund.gre.config.policy;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;

@Configuration(proxyBeanMethods = false)
class PolicyIngestionSecurityConfig {

  @Bean
  @Order(1)
  // 기존 적재 작업의 설정과 접근 권한을 유지합니다.
  @ConditionalOnProperty(name = "gre.policy.test.enabled", havingValue = "true")
  SecurityFilterChain policyIngestionSecurity(HttpSecurity http) throws Exception {
    var ingestionRoute =
        PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, "/rag/ingest");
    return http.securityMatcher(ingestionRoute)
        .csrf(csrf -> csrf.ignoringRequestMatchers(ingestionRoute))
        .authorizeHttpRequests(requests -> requests.anyRequest().hasRole("GMAIL_TEST"))
        .httpBasic(Customizer.withDefaults())
        .build();
  }
}
