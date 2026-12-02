package com.teamrefund.gre;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(properties = "gre.orchestrator.enabled=false")
class GreBackendApplicationTests {

  @Test
  void contextLoads() {}
}
