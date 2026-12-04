package com.teamrefund.gre.tool.policy;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.teamrefund.gre.ai.orchestrator.*;
import com.teamrefund.gre.ai.policy.*;
import com.teamrefund.gre.ai.review.CaseReviewResult;
import com.teamrefund.gre.exception.OrchestratorToolFailureException;
import com.teamrefund.gre.service.orchestrator.policy.OrchestratorPolicyService;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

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
    state.setCaseReviewResult(
        new CaseReviewResult(
            7L, AgentResultStatus.COMPLETED, null, null, null, null, null, null, null));
    var result =
        new PolicyReviewResult(7L, 15L, status, "Policy", List.of(), List.of(), null, List.of());
    when(service.review(state)).thenReturn(result);
    var steps = new ArrayList<AgentStepResult>();
    Consumer<AgentStepResult> progress = steps::add;
    var context =
        new OrchestratorToolContext("test1", state, null, null, progress, null).toToolContext();
    if (status == PolicySearchStatus.FAILED) {
      assertThatThrownBy(() -> tool.reviewPolicy(context))
          .isInstanceOfSatisfying(
              OrchestratorToolFailureException.class,
              failure -> assertThat(failure.getRemainingRetries()).isZero());
      assertThat(state.getPolicyReviewResult()).isNull();
      assertThatThrownBy(() -> tool.reviewPolicy(context))
          .isInstanceOf(OrchestratorToolFailureException.class);
    } else {
      assertThat(tool.reviewPolicy(context)).isSameAs(result);
      assertThat(state.getPolicyReviewResult()).isSameAs(result);
      assertThat(tool.reviewPolicy(context)).isSameAs(result);
    }
    assertThat(steps)
        .extracting(AgentStepResult::getStatus)
        .containsExactly(
            "PROCESSING", status == PolicySearchStatus.FAILED ? "FAILED" : "COMPLETED");
    verify(service).review(state);
    assertThat(steps).hasSize(2);
  }
}
