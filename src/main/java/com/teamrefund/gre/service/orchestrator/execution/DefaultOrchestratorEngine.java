package com.teamrefund.gre.service.orchestrator.execution;

import com.teamrefund.gre.ai.EmailDraftAgent;
import com.teamrefund.gre.ai.email.EmailDraftRequest;
import com.teamrefund.gre.ai.orchestrator.AgentExecutionContext;
import com.teamrefund.gre.ai.orchestrator.AgentResultStatus;
import com.teamrefund.gre.ai.orchestrator.AgentStepResult;
import com.teamrefund.gre.ai.orchestrator.NextAction;
import com.teamrefund.gre.ai.orchestrator.OrchestratorDecision;
import com.teamrefund.gre.ai.orchestrator.OrchestratorDecisionModel;
import com.teamrefund.gre.ai.orchestrator.OrchestratorEngine;
import com.teamrefund.gre.ai.orchestrator.OrchestratorState;
import com.teamrefund.gre.ai.orchestrator.OrchestratorToolContext;
import com.teamrefund.gre.ai.policy.PolicySearchStatus;
import com.teamrefund.gre.ai.review.CaseReviewResult;
import com.teamrefund.gre.exception.AiResponseException;
import com.teamrefund.gre.exception.OrchestratorExecutionException;
import com.teamrefund.gre.exception.OrchestratorFailure;
import com.teamrefund.gre.exception.OrchestratorToolFailureException;
import com.teamrefund.gre.service.orchestrator.context.OrchestratorContextService;
import com.teamrefund.gre.service.orchestrator.run.OrchestratorRunService;
import com.teamrefund.gre.tool.policy.PolicyReviewTools;
import com.teamrefund.gre.tool.review.CaseReviewTools;
import java.util.LinkedHashMap;
import java.util.List;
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
        new AgentStepResult(
            "orchestrator",
            null,
            "ORCHESTRATOR",
            "사건 검토 지휘",
            "PROCESSING",
            "요청 내용과 보유 증빙을 확인해 이번 사건에 필요한 검토를 고르고 있습니다.",
            null));
    var toolContext = createToolContext(state, loginId, trackedProgress);

    runs.throwIfCancelled(state.getRunId());
    state.setUnanalyzedPhotoIds(contexts.findPhotosNeedingAnalysis(state));

    // 지휘자 모델은 필요한 도구를 호출한 뒤 다음 행동을 제안합니다.
    var decision = decisionModel.decide(state, systemPrompt, toolContext);
    validation.validateDecision(state, decision);
    if (decision.getNextAction() == NextAction.REVIEW_POLICY) {
      try {
        caseReviewTools.reviewCase(toolContext);
        policyReviewTools.reviewPolicy(toolContext);
      } catch (OrchestratorToolFailureException exception) {
        throw new OrchestratorExecutionException(exception.getSafeErrorCode());
      }
      decision = decisionModel.decide(state, systemPrompt, toolContext);
      validation.validateDecision(state, decision);
      if (decision.getNextAction() == NextAction.REVIEW_POLICY) {
        throw new AiResponseException("Policy review cannot be the final Run action");
      }
    }
    var review = state.getCaseReviewResult();

    // 모델이 초안을 제안해도 최신 발송 상태를 다시 확인해 중복 초안 생성을 막습니다.
    if (decision.getNextAction() == NextAction.DRAFT_EMAIL
        && contexts.isAwaitingSellerReply(caseId)) {
      decision.setNextAction(NextAction.WAIT_FOR_SELLER_REPLY);
      decision.setRequiredInformation(List.of());
      decision.setReason("이미 판매자에게 이메일을 보냈습니다. 같은 스레드의 회신을 기다립니다.");
      log.info("판매자 회신 대기로 전환해 초안 생성 생략. runId={}, caseId={}", state.getRunId(), caseId);
    }

    if (decision.getNextAction() != NextAction.DRAFT_EMAIL) {
      decision.setDraftPurpose(null);
    }

    var policy = state.getPolicyReviewResult();
    if (policy != null && policy.getSearchStatus() == PolicySearchStatus.FAILED) {
      throw new OrchestratorExecutionException("POLICY_REVIEW_FAILED");
    }

    // 검토 완료를 제안하려면 두 검토 도구의 실제 결과가 모두 있어야 합니다.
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

    // 진행 콜백에 지휘자 단계 완료를 알리고, Run 완료 저장에 사용할 결과를 반환합니다.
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

  /** 사건 검토가 실패하면 재실행 가능한 오류는 원래 코드로 Worker에 전달합니다. */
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

    // 외부 모델 응답을 기다리는 동안 Run이 교체될 수 있으므로 완료 보고 전에 다시 확인합니다.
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
    // CaseReviewService에서 검증한 사건 검토 결과를 현재 Run 상태에 반영합니다.
    Consumer<CaseReviewResult> resultConsumer =
        result -> {
          state.setCaseReviewResult(result);
          requireSuccessfulReview(state, trackedProgress);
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
