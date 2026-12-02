package com.teamrefund.gre.service.orchestrator.policy;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.teamrefund.gre.ai.PolicyReviewAgent;
import com.teamrefund.gre.ai.orchestrator.*;
import com.teamrefund.gre.ai.policy.*;
import com.teamrefund.gre.ai.review.CaseReviewResult;
import com.teamrefund.gre.service.orchestrator.context.OrchestratorContextService;
import com.teamrefund.gre.service.orchestrator.execution.OrchestratorValidationService;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

class OrchestratorPolicyServiceTest {
  private final PolicyReviewAgent agent = mock(PolicyReviewAgent.class);
  private final OrchestratorContextService contexts = mock(OrchestratorContextService.class);
  private final OrchestratorPolicyPersistenceService persistence =
      mock(OrchestratorPolicyPersistenceService.class);
  private final OrchestratorPolicyService service =
      new OrchestratorPolicyService(
          agent,
          contexts,
          new OrchestratorValidationService(),
          JsonMapper.builder().build(),
          persistence);

  private OrchestratorState state(String site) {
    var state =
        new OrchestratorState(
            11,
            "CASE_CREATED",
            new CaseContext(
                7L,
                "ANALYZING",
                "REFUND_DELAY",
                "Store",
                site,
                "ORDER",
                null,
                129000L,
                "Refund",
                List.of(),
                List.of(),
                List.of()),
            List.of());
    state.setCaseReviewResult(
        new CaseReviewResult(
            7L,
            AgentResultStatus.COMPLETED,
            "Actual case review",
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            null));
    return state;
  }

  private PolicyReviewResult result(PolicySearchStatus status) {
    return new PolicyReviewResult(
        7L, 15L, status, "Policy review", List.of(), List.of(), null, List.of());
  }

  @Test
  void passesActualReviewAndServerExecutionScopeAndKeepsNoPolicyAsNormalResult() {
    var state = state("https://www.ebay.com/item/123");
    when(persistence.save(any(), any())).thenReturn(result(PolicySearchStatus.POLICY_NOT_FOUND));
    assertThat(service.review(state).getSearchStatus())
        .isEqualTo(PolicySearchStatus.POLICY_NOT_FOUND);
    var order = inOrder(contexts, agent, persistence);
    order.verify(contexts).requireLoginId(state);
    order.verify(agent).reviewPolicy(contains("Actual case review"));
    order
        .verify(persistence)
        .save(
            any(),
            argThat(
                execution ->
                    execution.getRunId() == 11L
                        && execution.getCaseId() == 7L
                        && execution.getStepId().equals("policy-review")));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "example.com",
        "ebay.com.attacker.test",
        "https://notebay.com",
        "https://ebay.com@attacker.test"
      })
  void unsupportedSitesAreNotAssessed(String site) {
    assertThat(service.review(state(site)).getSearchStatus())
        .isEqualTo(PolicySearchStatus.NOT_ASSESSED);
    verifyNoInteractions(agent);
  }

  @Test
  void rejectsPolicyCallWithoutCompletedCaseReview() {
    var state = state("ebay.com");
    state.setCaseReviewResult(null);
    assertThatThrownBy(() -> service.review(state)).isInstanceOf(IllegalStateException.class);
    verifyNoInteractions(agent);
  }

  @Test
  void ownerFailureDoesNotBecomeAnAgentResult() {
    var state = state("ebay.com");
    doThrow(new IllegalStateException("inactive owner")).when(contexts).requireLoginId(state);
    assertThatThrownBy(() -> service.review(state)).isInstanceOf(IllegalStateException.class);
    verifyNoInteractions(agent);
  }

  @Test
  void modelOrSaveFailureReturnsSafeFailureWithoutRepeatingTheSave() {
    when(agent.reviewPolicy(anyString())).thenThrow(new IllegalStateException("secret"));
    var result = service.review(state("ebay.com"));
    assertThat(result.getSearchStatus()).isEqualTo(PolicySearchStatus.FAILED);
    assertThat(result.getSearchNote()).doesNotContain("secret");
    verify(agent).reviewPolicy(anyString());
    verifyNoInteractions(persistence);
  }

  @Test
  void rejectsResultBelongingToAnotherCase() {
    var result = result(PolicySearchStatus.EVIDENCE_SUFFICIENT);
    result.setCaseId(99L);
    when(persistence.save(any(), any())).thenReturn(result);
    assertThat(service.review(state("ebay.com")).getSearchStatus())
        .isEqualTo(PolicySearchStatus.FAILED);
  }
}
