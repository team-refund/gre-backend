package com.teamrefund.gre.tool.policy;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.teamrefund.gre.ai.orchestrator.*;
import com.teamrefund.gre.ai.policy.*;
import com.teamrefund.gre.service.orchestrator.policy.OrchestratorPolicyService;
import com.teamrefund.gre.tool.review.CaseReviewTools;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.ai.chat.model.ToolContext;

class PolicyReviewToolsTest {
  @ParameterizedTest
  @EnumSource(
      value = PolicySearchStatus.class,
      names = {
        "EVIDENCE_SUFFICIENT",
        "EVIDENCE_INSUFFICIENT",
        "POLICY_NOT_FOUND",
        "NOT_ASSESSED",
        "FAILED"
      })
  void updatesRunStateAndProgressAndDoesNotSaveAgain(PolicySearchStatus status) {
    var service = mock(OrchestratorPolicyService.class);
    var tool = new PolicyReviewTools(service);
    var state = new OrchestratorState(11, "CASE_CREATED", null, List.of());
    var result =
        new PolicyReviewResult(7L, 15L, status, "Policy", List.of(), List.of(), null, List.of());
    when(service.review(state)).thenReturn(result);
    var steps = new ArrayList<AgentStepResult>();
    CaseReviewTools.Progress progress = steps::add;
    var context =
        new ToolContext(Map.of(PolicyReviewTools.STATE, state, CaseReviewTools.PROGRESS, progress));
    assertThat(tool.reviewPolicy(context)).isSameAs(result);
    assertThat(state.getPolicyReviewResult()).isSameAs(result);
    assertThat(steps)
        .extracting(AgentStepResult::getStatus)
        .containsExactly(
            "PROCESSING", status == PolicySearchStatus.FAILED ? "FAILED" : "COMPLETED");
    assertThat(tool.reviewPolicy(context)).isSameAs(result);
    verify(service).review(state);
    assertThat(steps).hasSize(2);
  }
}
