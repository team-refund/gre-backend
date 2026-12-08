package com.teamrefund.gre.service.orchestrator.execution;

import com.teamrefund.gre.ai.EmailDraftAgent;
import com.teamrefund.gre.ai.email.EmailDraftRequest;
import com.teamrefund.gre.ai.orchestrator.AgentExecutionContext;
import com.teamrefund.gre.ai.orchestrator.AgentStepResult;
import com.teamrefund.gre.ai.orchestrator.NextAction;
import com.teamrefund.gre.ai.orchestrator.OrchestratorDecision;
import com.teamrefund.gre.ai.orchestrator.OrchestratorDecisionModel;
import com.teamrefund.gre.ai.orchestrator.OrchestratorEngine;
import com.teamrefund.gre.ai.orchestrator.OrchestratorState;
import com.teamrefund.gre.ai.orchestrator.OrchestratorToolContext;
import com.teamrefund.gre.ai.review.CaseReviewResult;
import com.teamrefund.gre.service.orchestrator.context.OrchestratorContextService;
import com.teamrefund.gre.service.orchestrator.run.OrchestratorRunService;
import com.teamrefund.gre.tool.policy.PolicyReviewTools;
import com.teamrefund.gre.tool.review.CaseReviewTools;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/** 지휘자 AI가 사건 검토 도구를 호출하고, 서버가 검토 결과와 최종 판단을 검증합니다. */
@Service
@RequiredArgsConstructor
@Slf4j
public class DefaultOrchestratorEngine implements OrchestratorEngine {
  private final OrchestratorDecisionModel decisionModel;
  private final OrchestratorContextService contexts;
  private final OrchestratorValidationService validation;
  private final JsonMapper jsonMapper;
  private final OrchestratorRunService runs;
  private final EmailDraftAgent emailDraftAgent;
  private final CaseReviewTools caseReviewTools;
  private final PolicyReviewTools policyReviewTools;

  @Override
  public Result execute(
      OrchestratorState state, String systemPrompt, Consumer<AgentStepResult> progress) {
    // 현재 Run과 사건의 범위를 검증하고 도구가 사용할 로그인 ID를 조회합니다.
    validation.validateState(state);
    var trackedProgress = createProgressCallback(state, progress);
    var loginId = contexts.requireLoginId(state);
    long caseId = state.getCaseContext().getCaseId();
    state.setAwaitingSellerReply(contexts.isAwaitingSellerReply(caseId));

    trackedProgress.accept(
        orchestratorStep("PROCESSING", "요청 내용과 보유 증빙을 확인해 이번 사건에 필요한 검토를 고르고 있습니다.", null));
    var toolContext = createToolContext(state, loginId, trackedProgress);

    runs.throwIfCancelled(state.getRunId());
    state.setUnanalyzedPhotoIds(contexts.findPhotosNeedingAnalysis(state));

    var decisionPrompt =
        state.isAwaitingSellerReply()
            ? systemPrompt + "\n\nReview time (UTC): " + Instant.now()
            : systemPrompt;
    var decision = decideNextAction(state, decisionPrompt, toolContext);
    applySellerReplyStatus(state, decision, caseId);
    validation.validateFinalAction(state, decision);
    if (decision.getNextAction() == NextAction.DRAFT_EMAIL) {
      generateEmailDraft(state, decision, trackedProgress);
    }

    // 진행 콜백에 지휘자 단계 완료를 알리고, Run 완료 저장에 사용할 결과를 반환합니다.
    state.setDecision(decision);
    state.setMissingInformation(
        decision.getRequiredInformation() == null ? List.of() : decision.getRequiredInformation());
    trackedProgress.accept(orchestratorStep("COMPLETED", "검토 결과와 다음 행동을 정리했습니다.", null));

    return createResult(state);
  }

  /** 정책 검토가 필요하면 사건·정책 검토를 실행한 뒤 최종 행동을 한 번 더 판단합니다. */
  private OrchestratorDecision decideNextAction(
      OrchestratorState state, String systemPrompt, ToolContext toolContext) {
    var decision = decideAndValidate(state, systemPrompt, toolContext);
    var action = decision.getNextAction();
    boolean explicitReview = action == NextAction.REVIEW_POLICY;
    boolean refreshReviews =
        (action == NextAction.DRAFT_EMAIL || action == NextAction.FINISH_RUN)
            && (state.getCaseReviewResult() == null || state.getPolicyReviewResult() == null)
            && OrchestratorValidationService.requireToolContext(toolContext)
                .isReviewsInvalidatedByEvidence();
    if (explicitReview || refreshReviews) {
      if (explicitReview || state.getCaseReviewResult() == null) {
        caseReviewTools.reviewCase(toolContext);
      }
      if (explicitReview || state.getPolicyReviewResult() == null) {
        policyReviewTools.reviewPolicy(toolContext);
      }
      decision = decideAndValidate(state, systemPrompt, toolContext);
    }
    return decision;
  }

  /** 모델이 제안한 행동을 현재 실행 상태와 대조해 검증합니다. */
  private OrchestratorDecision decideAndValidate(
      OrchestratorState state, String systemPrompt, ToolContext toolContext) {
    var decision = decisionModel.decide(state, systemPrompt, toolContext);
    validation.validateDecision(state, decision);
    return decision;
  }

  /** 최신 발송 상태를 반영해 중복 초안 생성을 막고, 초안 작성에만 작성 목적을 남깁니다. */
  private void applySellerReplyStatus(
      OrchestratorState state, OrchestratorDecision decision, long caseId) {
    if (decision.getNextAction() != NextAction.DRAFT_EMAIL) {
      decision.setDraftPurpose(null);
      return;
    }
    boolean awaitingReply = contexts.isAwaitingSellerReply(caseId);
    if (state.isAwaitingSellerReply()
        && !awaitingReply
        && "FOLLOW_UP".equals(decision.getDraftPurpose())) {
      decision.setNextAction(NextAction.FINISH_RUN);
      decision.setRequiredInformation(List.of());
      decision.setReason("검토 중 판매자의 답신이 확인되었습니다. 최신 답신을 확인해 주세요.");
    } else if (awaitingReply && !canFollowUp(state, decision, caseId)) {
      decision.setNextAction(NextAction.WAIT_FOR_SELLER_REPLY);
      decision.setRequiredInformation(List.of());
      decision.setReason("이미 판매자에게 이메일을 보냈습니다. 같은 스레드의 회신을 기다립니다.");
      log.info("판매자 회신 대기로 전환해 초안 생성 생략. runId={}, caseId={}", state.getRunId(), caseId);
    }

    if (decision.getNextAction() != NextAction.DRAFT_EMAIL) {
      decision.setDraftPurpose(null);
    }
  }

  private boolean canFollowUp(OrchestratorState state, OrchestratorDecision decision, long caseId) {
    var review = state.getCaseReviewResult();
    if (!state.isAwaitingSellerReply()
        || !"FOLLOW_UP".equals(decision.getDraftPurpose())
        || review == null
        || state.getPolicyReviewResult() == null) {
      return false;
    }
    var outbound = contexts.findLatestOutbound(caseId);
    var reviewedMessages = review.getReviewedMessageIds();
    return outbound != null
        && outbound.getMessageId() != null
        && reviewedMessages != null
        && reviewedMessages.contains(outbound.getMessageId());
  }

  /** 검토 결과를 바탕으로 초안을 생성하고, 완료 서비스에 넘길 상태에 담습니다. */
  private void generateEmailDraft(
      OrchestratorState state, OrchestratorDecision decision, Consumer<AgentStepResult> progress) {
    long runId = state.getRunId();
    long caseId = state.getCaseContext().getCaseId();
    var purpose = decision.getDraftPurpose();
    var attachmentIds =
        decision.getSupportingEvidenceIds() == null
            ? List.<Long>of()
            : decision.getSupportingEvidenceIds().stream().distinct().toList();

    runs.throwIfCancelled(runId);
    var request =
        new EmailDraftRequest(
            new AgentExecutionContext(runId, caseId, "email-draft", "orchestrator"),
            state.getCaseContext(),
            state.getCaseReviewResult(),
            state.getPolicyReviewResult(),
            purpose,
            contexts.requireMerchantEmail(caseId),
            "en",
            attachmentIds);

    progress.accept(
        emailDraftStep("PROCESSING", "검토한 사건 자료를 바탕으로 판매자에게 확인하거나 요청할 내용을 초안으로 작성하고 있습니다.", null));
    long startedAt = System.nanoTime();
    log.info(
        "이메일 초안 생성 시작. runId={}, caseId={}, purpose={}, attachmentCount={}",
        runId,
        caseId,
        purpose,
        attachmentIds.size());

    var draft = emailDraftAgent.run(request);
    validation.validateGeneratedDraft(state, draft);
    state.setEmailDraftResult(draft);

    // 외부 모델 응답을 기다리는 동안 Run이 교체될 수 있으므로 완료 보고 전에 다시 확인합니다.
    runs.throwIfCancelled(runId);
    log.info(
        "이메일 초안 생성 완료. runId={}, caseId={}, elapsedMs={}",
        runId,
        caseId,
        (System.nanoTime() - startedAt) / 1_000_000);
    progress.accept(emailDraftStep("COMPLETED", "이메일 초안을 작성했습니다.", null));
  }

  /** 시작·완료·실패 이벤트가 같은 지휘자 단계 ID를 사용하도록 구성합니다. */
  private AgentStepResult orchestratorStep(String status, String summary, String code) {
    return new AgentStepResult(
        "orchestrator", null, "ORCHESTRATOR", "사건 검토 지휘", status, summary, code);
  }

  private AgentStepResult emailDraftStep(String status, String summary, String code) {
    return new AgentStepResult(
        "email-draft", "orchestrator", "EMAIL_DRAFT", "이메일 초안 작성", status, summary, code);
  }

  /** 같은 단계는 최신 상태로 교체하고, 상태 갱신 후 Worker의 저장·SSE 콜백을 호출합니다. */
  private Consumer<AgentStepResult> createProgressCallback(
      OrchestratorState state, Consumer<AgentStepResult> progress) {
    var runSteps = new LinkedHashMap<String, AgentStepResult>();
    return step -> {
      synchronized (runSteps) {
        runSteps.put(step.getStepId(), step);
        state.setSteps(List.copyOf(runSteps.values()));
        progress.accept(step);
      }
    };
  }

  /** 사용자·Run 범위와 콜백은 서버가 주입합니다. 모델의 도구 인수로 바꿀 수 없습니다. */
  private ToolContext createToolContext(
      OrchestratorState state, String loginId, Consumer<AgentStepResult> trackedProgress) {
    var execution =
        new AgentExecutionContext(
            state.getRunId(), state.getCaseContext().getCaseId(), "case-review", "orchestrator");
    // CaseReviewService에서 검증한 사건 검토 결과를 현재 Run 상태에 반영합니다.
    Consumer<CaseReviewResult> resultConsumer =
        result -> {
          state.setCaseReviewResult(result);
          validation.requireSuccessfulCaseReview(state);
          // 사건 검토를 다시 수행했다면 이전 입력으로 만든 정책 결과를 재사용하지 않습니다.
          state.setPolicyReviewResult(null);
        };

    return new OrchestratorToolContext(
            loginId,
            state,
            execution,
            () -> runs.throwIfCancelled(state.getRunId()),
            trackedProgress,
            resultConsumer)
        .toToolContext();
  }

  /** 판단과 실제 검토 결과만 직렬화합니다. 내부 상태 전체는 저장하지 않습니다. */
  private Result createResult(OrchestratorState state) {
    var decision = state.getDecision();
    var review = state.getCaseReviewResult();
    var output = new LinkedHashMap<String, Object>();
    output.put("decision", decision);
    if (review != null) {
      output.put("caseReviewResult", review);
    }
    if (state.getPolicyReviewResult() != null) {
      output.put("policyReviewResult", state.getPolicyReviewResult());
    }
    var result = new Result(decision, jsonMapper.writeValueAsString(output));
    result.setEmailDraft(state.getEmailDraftResult());
    return result;
  }
}
