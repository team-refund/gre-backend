package com.teamrefund.gre.config.policy;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.IpAddressMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;

@Configuration(proxyBeanMethods = false)
class PolicyRagTestConfig {

  @Bean
  @Order(1)
  @ConditionalOnProperty(name = "gre.policy.test.enabled", havingValue = "true")
  SecurityFilterChain policyRagTestSecurity(
      HttpSecurity http,
      @Value("${gre.policy.test.allow-local-anonymous:false}") boolean allowLocalAnonymous)
      throws Exception {
    var matcher = PathPatternRequestMatcher.withDefaults();
    var testRoute = matcher.matcher(HttpMethod.GET, "/rag");
    var reviewRoute = matcher.matcher(HttpMethod.POST, "/rag/review");
    var ingestionRoute = matcher.matcher(HttpMethod.POST, "/rag/ingest");
    return http.securityMatcher(new OrRequestMatcher(testRoute, reviewRoute, ingestionRoute))
        .csrf(csrf -> csrf.ignoringRequestMatchers(reviewRoute, ingestionRoute))
        .authorizeHttpRequests(
            requests -> {
              if (allowLocalAnonymous) {
                var loopback =
                    new OrRequestMatcher(
                        new IpAddressMatcher("127.0.0.1"), new IpAddressMatcher("::1"));
                requests
                    .requestMatchers(
                        request ->
                            loopback.matches(request)
                                && (testRoute.matches(request) || reviewRoute.matches(request)))
                    .permitAll();
              }
              requests.anyRequest().hasRole("GMAIL_TEST");
            })
        .httpBasic(Customizer.withDefaults())
        .build();
  }
}
