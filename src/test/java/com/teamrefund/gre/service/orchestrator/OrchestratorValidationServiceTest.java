package com.teamrefund.gre.service.orchestrator;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.teamrefund.gre.ai.analysis.CaseAnalysisResult;
import com.teamrefund.gre.ai.analysis.EvidenceAnalysisResult;
import com.teamrefund.gre.ai.orchestrator.AgentResultStatus;
import com.teamrefund.gre.ai.orchestrator.CaseContext;
import com.teamrefund.gre.ai.orchestrator.OrchestratorState;
import com.teamrefund.gre.ai.policy.PolicyReviewRequest;
import java.util.List;
import org.junit.jupiter.api.Test;

class OrchestratorValidationServiceTest {
  private final OrchestratorValidationService service = new OrchestratorValidationService();

  private OrchestratorState state() {
    var context =
        new CaseContext(
            7L,
            "ANALYZING",
            "REFUND_DELAY",
            "Store",
            "example.com",
            "ORDER-1",
            null,
            129000L,
            "Refund",
            List.of(),
            List.of(9L),
            List.of(10L));
    return new OrchestratorState(11L, "CASE_CREATED", context, List.of());
  }

  @Test
  void acceptsValidState() {
    assertThatCode(() -> service.validateState(state())).doesNotThrowAnyException();
  }

  @Test
  void rejectsResultChangedToAnotherCaseThroughSetter() {
    var result =
        new CaseAnalysisResult(
            7L,
            AgentResultStatus.COMPLETED,
            "Summary",
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            null);
    var state = state();
    state.setCaseAnalysisResult(result);
    result.setCaseId(8L);
    assertThatThrownBy(() -> service.validateState(state))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void rejectsEvidenceOutsideCaseContext() {
    var state = state();
    state.setEvidenceAnalysisResults(
        List.of(
            new EvidenceAnalysisResult(
                7L, 99L, AgentResultStatus.COMPLETED, "Evidence", List.of(), List.of(), null)));
    assertThatThrownBy(() -> service.validateState(state))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void rejectsMissingRunId() {
    var state = state();
    state.setRunId(null);
    assertThatThrownBy(() -> service.validateState(state))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void rejectsBlankPolicyAnalysis() {
    var request = new PolicyReviewRequest(" ", "ebay");
    assertThatThrownBy(() -> service.validatePolicyReviewRequest(request))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void rejectsMissingPlatform() {
    var request = new PolicyReviewRequest("Case analysis", null);
    assertThatThrownBy(() -> service.validatePolicyReviewRequest(request))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void acceptsRemotePolicyServiceInput() {
    var request = new PolicyReviewRequest("Case analysis", "ebay");
    assertThatCode(() -> service.validatePolicyReviewRequest(request)).doesNotThrowAnyException();
  }
}
