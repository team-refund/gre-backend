package com.teamrefund.gre.service.orchestrator.execution;

import com.teamrefund.gre.ai.EmailDraftAgent;
import com.teamrefund.gre.ai.analysis.EvidenceAnalysisRequest;
import com.teamrefund.gre.ai.email.EmailDraftRequest;
import com.teamrefund.gre.ai.orchestrator.AgentExecutionContext;
import com.teamrefund.gre.ai.orchestrator.AgentResultStatus;
import com.teamrefund.gre.ai.orchestrator.AgentStepResult;
import com.teamrefund.gre.ai.orchestrator.NextAction;
import com.teamrefund.gre.ai.orchestrator.OrchestratorDecision;
import com.teamrefund.gre.ai.orchestrator.OrchestratorDecisionModel;
import com.teamrefund.gre.ai.orchestrator.OrchestratorEngine;
import com.teamrefund.gre.ai.orchestrator.OrchestratorState;
import com.teamrefund.gre.ai.policy.PolicySearchStatus;
import com.teamrefund.gre.exception.AiResponseException;
import com.teamrefund.gre.exception.OrchestratorExecutionException;
import com.teamrefund.gre.exception.OrchestratorFailure;
import com.teamrefund.gre.service.orchestrator.context.OrchestratorContextService;
import com.teamrefund.gre.service.orchestrator.run.OrchestratorRunService;
import com.teamrefund.gre.tool.image.ImageAnalysisTools;
import com.teamrefund.gre.tool.policy.PolicyReviewTools;
import com.teamrefund.gre.tool.review.CaseReviewTools;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
  private static final Set<String> DRAFT_PURPOSES =
      Set.of(
          "REFUND_REQUEST", "PAYMENT_CORRECTION", "ADDITIONAL_INFORMATION", "FOLLOW_UP", "OTHER");
  private static final String EMAIL_DRAFT_GENERATION_FAILED = "EMAIL_DRAFT_GENERATION_FAILED";

  private final OrchestratorDecisionModel decisionModel;
  private final OrchestratorContextService contexts;
  private final OrchestratorValidationService validation;
  private final JsonMapper jsonMapper;
  private final OrchestratorRunService runs;
  private final ImageAnalysisTools imageTools;
  private final EmailDraftAgent emailDraftAgent;

  @Override
  public Result execute(
      OrchestratorState state, String systemPrompt, Consumer<AgentStepResult> progress) {
    validation.validateState(state);
    var trackedProgress = createProgressCallback(state, progress);
    var loginId = contexts.requireLoginId(state);
    long caseId = state.getCaseContext().getCaseId();
    state.setAwaitingSellerReply(contexts.isAwaitingSellerReply(caseId));
    trackedProgress.accept(
        new AgentStepResult(
            "orchestrator", null, "ORCHESTRATOR", "사건 검토 지휘", "PROCESSING", "사건 검토를 시작합니다.", null));
    var toolContext = createToolContext(state, loginId, trackedProgress);
    runs.throwIfCancelled(state.getRunId());
    var photoIds = contexts.findPhotosNeedingAnalysis(state);
    if (!photoIds.isEmpty()) {
      imageTools.analyzeEvidenceImage(
          new EvidenceAnalysisRequest(null, null, photoIds), toolContext);
      validation.validateState(state);
    }
    var decision = decisionModel.decide(state, systemPrompt, toolContext);
    var review = state.getCaseReviewResult();
    requireSuccessfulReview(state, trackedProgress);
    validation.validateDecision(state, decision);
    if (decision.getNextAction() == NextAction.DRAFT_EMAIL
        && contexts.isAwaitingSellerReply(caseId)) {
      decision.setNextAction(NextAction.WAIT_FOR_SELLER_REPLY);
      decision.setRequiredInformation(List.of());
      decision.setReason("이미 판매자에게 이메일을 보냈습니다. 같은 스레드의 회신을 기다립니다.");
      log.info("판매자 회신 대기로 전환해 초안 생성 생략. runId={}, caseId={}", state.getRunId(), caseId);
    }
    // 현재 행동에 사용하지 않는 모델 응답 필드는 제거합니다. 이메일 작성 여부는 nextAction으로 판단합니다.
    if (decision.getNextAction() != NextAction.DRAFT_EMAIL) {
      decision.setDraftPurpose(null);
    }
    var policy = state.getPolicyReviewResult();
    if (policy != null && policy.getSearchStatus() == PolicySearchStatus.FAILED) {
      throw new OrchestratorExecutionException("POLICY_REVIEW_FAILED");
    }
    if (decision.getNextAction() == NextAction.FINISH_RUN && review == null) {
      throw new IllegalStateException(
          "Cannot conclude review without calling the case review tool");
    }
    if (decision.getNextAction() == NextAction.FINISH_RUN && policy == null) {
      throw new IllegalStateException("Cannot conclude review without calling the policy tool");
    }
    if (decision.getNextAction() == NextAction.DRAFT_EMAIL) {
      if (review == null
          || policy == null
          || decision.getDraftPurpose() == null
          || !DRAFT_PURPOSES.contains(decision.getDraftPurpose())) {
        throw new AiResponseException("Email drafting requires reviews and a valid purpose");
      }
      generateEmailDraft(state, decision, trackedProgress);
    }
    state.setDecision(decision);
    state.setMissingInformation(
        decision.getRequiredInformation() == null ? List.of() : decision.getRequiredInformation());
    trackedProgress.accept(
        new AgentStepResult(
            "orchestrator",
            null,
            "ORCHESTRATOR",
            "사건 검토 지휘",
            "COMPLETED",
            "검토 결과와 다음 행동을 정리했습니다.",
            null));
    return createResult(state);
  }

  private void requireSuccessfulReview(
      OrchestratorState state, Consumer<AgentStepResult> progress) {
    var review = state.getCaseReviewResult();
    if (review == null || review.getStatus() == AgentResultStatus.COMPLETED) {
      return;
    }
    var code =
        OrchestratorFailure.isRetryable(review.getSafeErrorCode())
            ? review.getSafeErrorCode()
            : "CASE_REVIEW_FAILED";
    progress.accept(
        new AgentStepResult(
            "orchestrator",
            null,
            "ORCHESTRATOR",
            "사건 검토 지휘",
            "FAILED",
            "사건 검토에 실패해 실행을 중단했습니다.",
            code));
    throw new OrchestratorExecutionException(code);
  }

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
    progress.accept(emailDraftStep("PROCESSING", "판매자에게 보낼 초안을 작성하고 있습니다.", null));
    long startedAt = System.nanoTime();
    log.info(
        "이메일 초안 생성 시작. runId={}, caseId={}, purpose={}, attachmentCount={}",
        runId,
        caseId,
        purpose,
        attachmentIds.size());
    try {
      var draft = emailDraftAgent.run(request);
      if (draft == null
          || draft.getStatus() != AgentResultStatus.COMPLETED
          || draft.isClarificationRequired()) {
        throw new OrchestratorExecutionException(EMAIL_DRAFT_GENERATION_FAILED);
      }
      state.setEmailDraftResult(draft);
      validation.validateState(state);
    } catch (RuntimeException exception) {
      var code = OrchestratorFailure.classify(exception, EMAIL_DRAFT_GENERATION_FAILED);
      log.warn("이메일 초안 생성 실패. runId={}, caseId={}, errorCode={}", runId, caseId, code);
      progress.accept(emailDraftStep("FAILED", "이메일 초안을 작성하지 못했습니다.", code));
      throw new OrchestratorExecutionException(code);
    }
    runs.throwIfCancelled(runId);
    log.info(
        "이메일 초안 생성 완료. runId={}, caseId={}, elapsedMs={}",
        runId,
        caseId,
        (System.nanoTime() - startedAt) / 1_000_000);
    progress.accept(emailDraftStep("COMPLETED", "이메일 초안을 작성했습니다.", null));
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
    CaseReviewTools.Progress callback = trackedProgress::accept;
    // 도구 결과를 현재 Run 상태에 반영하고 다른 사건의 결과인지 검증합니다.
    CaseReviewTools.ResultConsumer resultConsumer =
        result -> {
          state.setCaseReviewResult(result);
          requireSuccessfulReview(state, trackedProgress);
          // 사건 검토를 다시 수행했다면 이전 입력으로 만든 정책 결과를 재사용하지 않습니다.
          state.setPolicyReviewResult(null);
          validation.validateState(state);
        };
    return new ToolContext(
        Map.of(
            CaseReviewTools.CHECK_CANCELLATION,
                (Runnable) () -> runs.throwIfCancelled(state.getRunId()),
            PolicyReviewTools.STATE, state,
            CaseReviewTools.LOGIN_ID, loginId,
            CaseReviewTools.EXECUTION_CONTEXT, execution,
            CaseReviewTools.PROGRESS, callback,
            CaseReviewTools.RESULT, resultConsumer));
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
