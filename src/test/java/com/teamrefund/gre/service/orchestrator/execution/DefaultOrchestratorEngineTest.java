package com.teamrefund.gre.service.orchestrator.execution;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.teamrefund.gre.ai.EmailDraftAgent;
import com.teamrefund.gre.ai.email.EmailDraftResult;
import com.teamrefund.gre.ai.orchestrator.AgentResultStatus;
import com.teamrefund.gre.ai.orchestrator.AgentStepResult;
import com.teamrefund.gre.ai.orchestrator.CaseContext;
import com.teamrefund.gre.ai.orchestrator.NextAction;
import com.teamrefund.gre.ai.orchestrator.OrchestratorDecision;
import com.teamrefund.gre.ai.orchestrator.OrchestratorDecisionModel;
import com.teamrefund.gre.ai.orchestrator.OrchestratorState;
import com.teamrefund.gre.ai.orchestrator.OrchestratorToolContext;
import com.teamrefund.gre.ai.orchestrator.RequiredInformation;
import com.teamrefund.gre.ai.policy.PolicyReviewResult;
import com.teamrefund.gre.ai.policy.PolicySearchStatus;
import com.teamrefund.gre.ai.review.CaseReviewResult;
import com.teamrefund.gre.dto.query.gmail.CaseEmailMessageResult;
import com.teamrefund.gre.exception.AgentException;
import com.teamrefund.gre.service.orchestrator.context.OrchestratorContextService;
import com.teamrefund.gre.service.orchestrator.policy.OrchestratorPolicyService;
import com.teamrefund.gre.service.orchestrator.run.OrchestratorRunService;
import com.teamrefund.gre.tool.policy.PolicyReviewTools;
import com.teamrefund.gre.tool.review.CaseReviewTools;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.ai.chat.model.ToolContext;
import tools.jackson.databind.json.JsonMapper;

class DefaultOrchestratorEngineTest {
  private final OrchestratorDecisionModel model = mock(OrchestratorDecisionModel.class);
  private final OrchestratorContextService contexts = mock(OrchestratorContextService.class);
  private final EmailDraftAgent emailAgent = mock(EmailDraftAgent.class);
  private final CaseReviewTools caseReviewTools = mock(CaseReviewTools.class);
  private final PolicyReviewTools policyReviewTools = mock(PolicyReviewTools.class);
  private final DefaultOrchestratorEngine engine =
      new DefaultOrchestratorEngine(
          model,
          contexts,
          new OrchestratorValidationService(),
          JsonMapper.builder().build(),
          mock(OrchestratorRunService.class),
          emailAgent,
          caseReviewTools,
          policyReviewTools);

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
  void modelCanDecideBeforeAnalyzingAvailablePhotos() {
    var state = state();
    when(contexts.findPhotosNeedingAnalysis(state)).thenReturn(List.of(9L));
    var question = new RequiredInformation("order", "Order?", "TEXT", List.of(), true);
    when(model.decide(eq(state), anyString(), any()))
        .thenAnswer(
            call -> {
              assertThat(state.getUnanalyzedPhotoIds()).containsExactly(9L);
              assertThat(state.getEvidenceAnalysisResults()).isEmpty();
              return new OrchestratorDecision(
                  NextAction.REQUEST_USER_INFO,
                  "Missing order",
                  List.of(),
                  List.of(question),
                  null);
            });

    assertThat(engine.execute(state, "prompt", step -> {}).getNextAction())
        .isEqualTo("REQUEST_USER_INFO");
  }

  @ParameterizedTest
  @EnumSource(
      value = NextAction.class,
      names = {"REVIEW_POLICY", "DRAFT_EMAIL"})
  void performsRequiredReviewsAndDecidesAgainBeforeCompleting(NextAction initialAction) {
    var state = state();
    var review =
        new CaseReviewResult(
            7L,
            AgentResultStatus.COMPLETED,
            "Reviewed new photo",
            List.of(),
            List.of(),
            List.of(9L),
            List.of(),
            List.of(),
            null);
    var policy =
        new PolicyReviewResult(
            7L,
            3L,
            PolicySearchStatus.POLICY_NOT_FOUND,
            "No policy",
            List.of(),
            List.of(),
            null,
            List.of());
    when(caseReviewTools.reviewCase(any()))
        .thenAnswer(
            call -> {
              ToolContext context = call.getArgument(0);
              OrchestratorToolContext.find(context).orElseThrow().acceptCaseReviewResult(review);
              return review;
            });
    when(policyReviewTools.reviewPolicy(any()))
        .thenAnswer(
            call -> {
              assertThat(state.getCaseReviewResult()).isSameAs(review);
              state.setPolicyReviewResult(policy);
              return policy;
            });
    when(model.decide(eq(state), anyString(), any()))
        .thenAnswer(
            call -> {
              if (initialAction == NextAction.DRAFT_EMAIL) {
                state.setCaseReviewResult(review);
                state.setPolicyReviewResult(policy);
                ToolContext context = call.getArgument(2);
                OrchestratorToolContext.find(context)
                    .orElseThrow()
                    .invalidateReviewsAfterEvidenceChange();
              }
              return new OrchestratorDecision(
                  initialAction,
                  "Review needed",
                  List.of(),
                  List.of(),
                  initialAction == NextAction.DRAFT_EMAIL ? "REFUND_REQUEST" : null);
            })
        .thenAnswer(
            call -> {
              assertThat(state.getPolicyReviewResult()).isSameAs(policy);
              return new OrchestratorDecision(
                  NextAction.FINISH_RUN, "Reviewed", List.of(), List.of(), null);
            });

    var result = engine.execute(state, "prompt", step -> {});

    assertThat(result.getNextAction()).isEqualTo("FINISH_RUN");
    assertThat(result.getResultData()).contains("caseReviewResult", "policyReviewResult");
    verifyNoInteractions(emailAgent);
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
              assertThat(OrchestratorToolContext.find(context).orElseThrow().getLoginId())
                  .isEqualTo("test1");
              OrchestratorToolContext.find(context).orElseThrow().acceptCaseReviewResult(analysis);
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
  void caseReviewRefreshClearsPolicyResultBeforeReturningDecision() {
    var state = state();
    var previousPolicy =
        new PolicyReviewResult(
            7L,
            3L,
            PolicySearchStatus.POLICY_NOT_FOUND,
            "No policy",
            List.of(),
            List.of(),
            null,
            List.of());
    var refreshedReview =
        new CaseReviewResult(
            7L,
            AgentResultStatus.COMPLETED,
            "Refreshed",
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            null);
    state.setPolicyReviewResult(previousPolicy);
    when(model.decide(eq(state), anyString(), any()))
        .thenAnswer(
            call -> {
              ToolContext context = call.getArgument(2);
              OrchestratorToolContext.find(context)
                  .orElseThrow()
                  .acceptCaseReviewResult(refreshedReview);
              assertThat(state.getPolicyReviewResult()).isNull();
              return new OrchestratorDecision(
                  NextAction.REQUEST_USER_INFO, "Missing order", List.of(), List.of(), null);
            });

    var result = engine.execute(state, "prompt", step -> {});

    assertThat(state.getCaseReviewResult()).isSameAs(refreshedReview);
    assertThat(result.getResultData()).doesNotContain("policyReviewResult");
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

  @ParameterizedTest
  @EnumSource(
      value = NextAction.class,
      names = {"DRAFT_EMAIL", "FINISH_RUN"})
  void preservesWhetherSellerContactIsNeededWhenEvidenceIsSufficient(NextAction modelAction) {
    var state = state();
    var review =
        new CaseReviewResult(
            7L,
            AgentResultStatus.COMPLETED,
            "Reviewed",
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            null);
    var policy =
        new PolicyReviewResult(
            7L,
            3L,
            PolicySearchStatus.EVIDENCE_SUFFICIENT,
            "No policy",
            List.of(),
            List.of(),
            null,
            List.of());
    state.setCaseReviewResult(review);
    state.setPolicyReviewResult(policy);
    var draft =
        new EmailDraftResult(
            7L,
            AgentResultStatus.COMPLETED,
            "REFUND_REQUEST",
            "seller@example.com",
            "subject",
            "body",
            List.of(9L),
            "summary",
            List.of(),
            null);
    if (modelAction == NextAction.DRAFT_EMAIL) {
      when(contexts.requireMerchantEmail(7L)).thenReturn("seller@example.com");
      when(emailAgent.run(any())).thenReturn(draft);
    }
    var decision =
        new OrchestratorDecision(
            modelAction,
            "환불 검토 완료",
            List.of(9L, 9L),
            List.of(),
            modelAction == NextAction.DRAFT_EMAIL ? "REFUND_REQUEST" : null);
    when(model.decide(eq(state), anyString(), any())).thenReturn(decision);
    var result = engine.execute(state, "prompt", step -> {});
    assertThat(result.getNextAction()).isEqualTo(modelAction.name());
    if (modelAction == NextAction.FINISH_RUN) {
      assertThat(result.getEmailDraft()).isNull();
      verifyNoInteractions(emailAgent);
      return;
    }
    assertThat(result.getEmailDraft()).isSameAs(draft);
    assertThat(result.getEmailDraft().getAttachmentEvidenceIds()).containsExactly(9L);
    assertThat(result.getResultData()).doesNotContain("seller@example.com");
    verify(emailAgent)
        .run(
            argThat(
                request ->
                    request.getCaseReviewResult() == review
                        && request.getPolicyReviewResult() == policy
                        && request.getAttachmentEvidenceIds().equals(List.of(9L))
                        && request.getRecipientEmail().equals("seller@example.com")));
  }

  @Test
  void waitsForExistingOutboundMailInsteadOfGeneratingAnotherDraft() {
    var state = state();
    when(contexts.isAwaitingSellerReply(7L)).thenReturn(true);
    when(model.decide(eq(state), anyString(), any()))
        .thenAnswer(
            call -> {
              assertThat(state.isAwaitingSellerReply()).isTrue();
              return new OrchestratorDecision(
                  NextAction.DRAFT_EMAIL, "판매자 문의 필요", List.of(), List.of(), "REFUND_REQUEST");
            });

    var result = engine.execute(state, "prompt", step -> {});

    assertThat(result.getNextAction()).isEqualTo("WAIT_FOR_SELLER_REPLY");
    assertThat(result.getEmailDraft()).isNull();
    assertThat(state.getDecision().getDraftPurpose()).isNull();
    verifyNoInteractions(emailAgent);
  }

  @Test
  void draftsFollowUpAfterReviewingTheLatestOutbound() {
    var state = state();
    var outbound = new CaseEmailMessageResult();
    outbound.setMessageId(42L);
    state.setCaseReviewResult(
        new CaseReviewResult(
            7L,
            AgentResultStatus.COMPLETED,
            "Reviewed",
            List.of(),
            List.of(42L),
            List.of(),
            List.of(),
            List.of(),
            null));
    state.setPolicyReviewResult(
        new PolicyReviewResult(
            7L,
            3L,
            PolicySearchStatus.EVIDENCE_SUFFICIENT,
            "Reviewed",
            List.of(),
            List.of(),
            null,
            List.of()));
    when(contexts.isAwaitingSellerReply(7L)).thenReturn(true);
    when(contexts.findLatestOutbound(7L)).thenReturn(outbound);
    when(contexts.requireMerchantEmail(7L)).thenReturn("seller@example.com");
    when(model.decide(eq(state), argThat(prompt -> prompt.contains("Review time (UTC):")), any()))
        .thenReturn(
            new OrchestratorDecision(
                NextAction.DRAFT_EMAIL,
                "Reply deadline elapsed",
                List.of(),
                List.of(),
                "FOLLOW_UP"));
    var draft =
        new EmailDraftResult(
            7L,
            AgentResultStatus.COMPLETED,
            "FOLLOW_UP",
            "seller@example.com",
            "Follow-up",
            "Could you confirm the status?",
            List.of(),
            null,
            List.of(),
            null);
    when(emailAgent.run(any())).thenReturn(draft);

    var result = engine.execute(state, "prompt", step -> {});

    assertThat(result.getEmailDraft()).isSameAs(draft);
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
        .isInstanceOfSatisfying(
            AgentException.class,
            failure -> assertThat(failure.getSafeErrorCode()).isEqualTo("AI_RESPONSE_INVALID"))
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
        .isInstanceOf(AgentException.class)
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
        .isInstanceOfSatisfying(
            AgentException.class,
            failure -> assertThat(failure.getSafeErrorCode()).isEqualTo("AI_RESPONSE_INVALID"));
  }

  @Test
  void subAgentFailureIsClassifiedByOrchestrator() {
    var state = state();
    when(model.decide(eq(state), anyString(), any()))
        .thenAnswer(
            call -> {
              ToolContext context = call.getArgument(2);
              OrchestratorToolContext.find(context)
                  .orElseThrow()
                  .acceptCaseReviewResult(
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
            AgentException.class,
            error -> assertThat(error.getSafeErrorCode()).isEqualTo("CASE_REVIEW_FAILED"));
  }
}
