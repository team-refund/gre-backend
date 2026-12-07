package com.teamrefund.gre.ai.orchestrator;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;

/** 합성 사건 입력으로 실제 Responses API 첫 판단을 확인합니다. */
@SpringBootTest(properties = "gre.orchestrator.enabled=false")
@EnabledIfEnvironmentVariable(named = "GRE_ORCHESTRATOR_LIVE_TEST", matches = "true")
class OrchestratorDecisionLiveIntegrationTest {
  @Autowired private OrchestratorDecisionAgent agent;

  @Test
  void asksForEssentialInformationBeforeRunningAnyTool() throws Exception {
    var caseContext =
        new CaseContext(
            -1L,
            "ANALYZING",
            "REFUND_DELAY",
            "Synthetic store",
            null,
            null,
            null,
            null,
            "환불을 요청하지만 어느 주문인지 모르겠습니다. 주문번호는 사용자에게 물어봐야 합니다.",
            List.of(),
            List.of(),
            List.of());
    var state = new OrchestratorState(-1L, "CASE_CREATED", caseContext, List.of());
    var scope = new OrchestratorToolContext("synthetic-test", state, null, null, null, null);
    var prompt =
        new ClassPathResource("prompts/orchestrator.txt")
            .getContentAsString(StandardCharsets.UTF_8);

    var decision = agent.decide(state, prompt, scope.toToolContext());

    assertThat(decision.getNextAction()).isEqualTo(NextAction.REQUEST_USER_INFO);
    assertThat(decision.getRequiredInformation()).hasSize(1);
    assertThat(scope.getAttempts().getExecutionCount()).isZero();
  }
}
