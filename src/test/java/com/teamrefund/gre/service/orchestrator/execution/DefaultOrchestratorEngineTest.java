package com.teamrefund.gre.service.orchestrator.execution;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.teamrefund.gre.ai.analysis.EvidenceAnalysisRequest;
import com.teamrefund.gre.ai.orchestrator.*;
import com.teamrefund.gre.ai.policy.PolicyReviewResult;
import com.teamrefund.gre.ai.policy.PolicySearchStatus;
import com.teamrefund.gre.ai.review.CaseReviewResult;
import com.teamrefund.gre.exception.OrchestratorExecutionException;
import com.teamrefund.gre.service.orchestrator.context.OrchestratorContextService;
import com.teamrefund.gre.service.orchestrator.policy.OrchestratorPolicyService;
import com.teamrefund.gre.service.orchestrator.run.OrchestratorRunService;
import com.teamrefund.gre.tool.image.ImageAnalysisTools;
import com.teamrefund.gre.tool.policy.PolicyReviewTools;
import com.teamrefund.gre.tool.review.CaseReviewTools;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ToolContext;
import tools.jackson.databind.json.JsonMapper;

class DefaultOrchestratorEngineTest {
  private final OrchestratorDecisionModel model = mock(OrchestratorDecisionModel.class);
  private final OrchestratorContextService contexts = mock(OrchestratorContextService.class);
  private final ImageAnalysisTools imageTools = mock(ImageAnalysisTools.class);
  private final DefaultOrchestratorEngine engine =
      new DefaultOrchestratorEngine(
          model,
          contexts,
          new OrchestratorValidationService(),
          JsonMapper.builder().build(),
          mock(OrchestratorRunService.class),
          imageTools);

  private OrchestratorState state() {
    when(contexts.requireLoginId(any())).thenReturn("test1");
    return new OrchestratorState(
        11,
        "CASE_CREATED",
        new CaseContext(
            7L,
            "ANALYZING",
            "REFUND_DELAY",
            "Store",
            "example.com",
            "ORDER",
            null,
            129000L,
            "Refund",
            List.of(),
            List.of(9L),
            List.of()),
        List.of());
  }

  @Test
  void analyzesPhotosBeforeModelCanReviewTheCase() {
    var state = state();
    when(contexts.findPhotosNeedingAnalysis(state)).thenReturn(List.of(9L));
    when(model.decide(eq(state), anyString(), any()))
        .thenReturn(
            new OrchestratorDecision(
                NextAction.FINISH_RUN, "Reviewed", List.of(), List.of(), null));

    assertThatThrownBy(() -> engine.execute(state, "prompt", step -> {}))
        .hasMessageContaining("without calling the case review tool");

    var order = inOrder(imageTools, model);
    order
        .verify(imageTools)
        .analyzeEvidenceImage(
            argThat(
                (EvidenceAnalysisRequest request) -> request.getEvidenceIds().equals(List.of(9L))),
            any());
    order.verify(model).decide(eq(state), eq("prompt"), any());
  }

  @Test
  void modelChoosesToolAndResultFlowsIntoState() {
    var state = state();
    var analysis =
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
    when(model.decide(eq(state), anyString(), any()))
        .thenAnswer(
            call -> {
              ToolContext context = call.getArgument(2);
              assertThat(context.getContext().get(CaseReviewTools.LOGIN_ID)).isEqualTo("test1");
              ((CaseReviewTools.ResultConsumer) context.getContext().get(CaseReviewTools.RESULT))
                  .accept(analysis);
              var policyService = mock(OrchestratorPolicyService.class);
              when(policyService.review(state))
                  .thenReturn(
                      new PolicyReviewResult(
                          7L,
                          3L,
                          PolicySearchStatus.POLICY_NOT_FOUND,
                          "No policy",
                          List.of(),
                          List.of(),
                          null,
                          List.of()));
              new PolicyReviewTools(policyService).reviewPolicy(context);
              return new OrchestratorDecision(
                  NextAction.FINISH_RUN, "Reviewed", List.of(), List.of(), null);
            });
    var steps = new ArrayList<AgentStepResult>();
    var result = engine.execute(state, "prompt", steps::add);
    assertThat(state.getCaseReviewResult()).isSameAs(analysis);
    assertThat(result.getResultData()).contains("caseReviewResult");
    assertThat(result.getResultData()).contains("policyReviewResult");
    assertThat(steps)
        .extracting(AgentStepResult::getStatus)
        .containsExactly("PROCESSING", "PROCESSING", "COMPLETED", "COMPLETED");
  }

  @Test
  void mayAskForEssentialInputWithoutInvokingAnalysis() {
    var state = state();
    var question = new RequiredInformation("order", "Order?", "TEXT", List.of(), true);
    when(model.decide(eq(state), anyString(), any()))
        .thenReturn(
            new OrchestratorDecision(
                NextAction.REQUEST_USER_INFO, "Missing order", List.of(), List.of(question), null));
    var result = engine.execute(state, "prompt", step -> {});
    assertThat(state.getCaseReviewResult()).isNull();
    assertThat(result.getNextAction()).isEqualTo("REQUEST_USER_INFO");
  }

  @Test
  void ignoresDraftPurposeForInformationRequestAndStoresNormalizedDecision() {
    var state = state();
    var question = new RequiredInformation("deadline", "환불 기한은 언제인가요?", "TEXT", List.of(), true);
    var decision =
        new OrchestratorDecision(
            NextAction.REQUEST_USER_INFO,
            "추가 확인이 필요합니다.",
            List.of(),
            List.of(question),
            "REQUEST_REFUND");
    when(model.decide(eq(state), anyString(), any())).thenReturn(decision);
    var result = engine.execute(state, "prompt", step -> {});
    assertThat(result.getNextAction()).isEqualTo("REQUEST_USER_INFO");
    assertThat(state.getDecision().getDraftPurpose()).isNull();
    assertThat(
            JsonMapper.builder()
                .build()
                .readTree(result.getResultData())
                .path("decision")
                .path("draftPurpose")
                .isNull())
        .isTrue();
  }

  @Test
  void preservesDraftPurposeForEmailProposal() {
    var state = state();
    var decision =
        new OrchestratorDecision(
            NextAction.DRAFT_EMAIL, "환불 요청 초안을 제안합니다.", List.of(), List.of(), "REQUEST_REFUND");
    when(model.decide(eq(state), anyString(), any())).thenReturn(decision);
    var result = engine.execute(state, "prompt", step -> {});
    assertThat(result.getNextAction()).isEqualTo("DRAFT_EMAIL");
    assertThat(state.getDecision().getDraftPurpose()).isEqualTo("REQUEST_REFUND");
  }

  @Test
  void rejectsCompletionWithoutPolicyReview() {
    var state = state();
    state.setCaseReviewResult(
        new CaseReviewResult(
            7L,
            AgentResultStatus.COMPLETED,
            "Reviewed",
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            null));
    when(model.decide(eq(state), anyString(), any()))
        .thenReturn(
            new OrchestratorDecision(
                NextAction.FINISH_RUN, "Reviewed", List.of(), List.of(), null));
    assertThatThrownBy(() -> engine.execute(state, "prompt", step -> {}))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("policy tool");
  }

  @Test
  void policyFailureIsClassifiedAsRunFailure() {
    var state = state();
    state.setCaseReviewResult(
        new CaseReviewResult(
            7L,
            AgentResultStatus.COMPLETED,
            "Reviewed",
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            null));
    state.setPolicyReviewResult(
        new PolicyReviewResult(
            7L, null, PolicySearchStatus.FAILED, "Failed", List.of(), List.of(), null, List.of()));
    when(model.decide(eq(state), anyString(), any()))
        .thenReturn(
            new OrchestratorDecision(
                NextAction.FINISH_RUN, "Reviewed", List.of(), List.of(), null));
    assertThatThrownBy(() -> engine.execute(state, "prompt", step -> {}))
        .isInstanceOf(OrchestratorExecutionException.class)
        .hasMessage("POLICY_REVIEW_FAILED");
  }

  @Test
  void rejectsCompletionWithoutActualToolResult() {
    var state = state();
    when(model.decide(eq(state), anyString(), any()))
        .thenReturn(
            new OrchestratorDecision(
                NextAction.FINISH_RUN, "Reviewed", List.of(), List.of(), null));
    assertThatThrownBy(() -> engine.execute(state, "prompt", step -> {}))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void subAgentFailureIsClassifiedByOrchestrator() {
    var state = state();
    when(model.decide(eq(state), anyString(), any()))
        .thenAnswer(
            call -> {
              ToolContext context = call.getArgument(2);
              ((CaseReviewTools.ResultConsumer) context.getContext().get(CaseReviewTools.RESULT))
                  .accept(
                      new CaseReviewResult(
                          7L,
                          AgentResultStatus.FAILED,
                          "Failed",
                          List.of(),
                          List.of(),
                          List.of(),
                          List.of(),
                          List.of(),
                          "CASE_REVIEW_FAILED"));
              return null;
            });
    assertThatThrownBy(() -> engine.execute(state, "prompt", step -> {}))
        .isInstanceOfSatisfying(
            OrchestratorExecutionException.class,
            error -> assertThat(error.getSafeErrorCode()).isEqualTo("CASE_REVIEW_FAILED"));
  }
}
