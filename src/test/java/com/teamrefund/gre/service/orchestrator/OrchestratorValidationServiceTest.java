package com.teamrefund.gre.service.orchestrator;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.teamrefund.gre.ai.analysis.EvidenceAnalysisResult;
import com.teamrefund.gre.ai.orchestrator.AgentResultStatus;
import com.teamrefund.gre.ai.orchestrator.CaseContext;
import com.teamrefund.gre.ai.orchestrator.NextAction;
import com.teamrefund.gre.ai.orchestrator.OrchestratorDecision;
import com.teamrefund.gre.ai.orchestrator.OrchestratorState;
import com.teamrefund.gre.ai.orchestrator.RequiredInformation;
import com.teamrefund.gre.ai.policy.PolicyReviewRequest;
import com.teamrefund.gre.ai.review.CaseReviewResult;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class OrchestratorValidationServiceTest {
  private final OrchestratorValidationService service = new OrchestratorValidationService();

  @ParameterizedTest
  @EnumSource(NextAction.class)
  void acceptsEveryContractActionAsProposal(NextAction action) {
    var questions =
        action == NextAction.REQUEST_USER_INFO
            ? List.of(new RequiredInformation("delivery", "수령일을 알려주세요.", "TEXT", List.of(), true))
            : List.<RequiredInformation>of();
    var decision =
        new OrchestratorDecision(
            action,
            "다음 행동을 제안합니다.",
            List.of(),
            questions,
            action == NextAction.DRAFT_EMAIL ? "REQUEST_REFUND" : null);
    assertThatCode(() -> service.validateDecision(state(), decision)).doesNotThrowAnyException();
  }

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
        new CaseReviewResult(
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
    state.setCaseReviewResult(result);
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
