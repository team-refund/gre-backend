package com.teamrefund.gre.service.orchestrator.execution;

import com.teamrefund.gre.ai.email.EmailDraftResult;
import com.teamrefund.gre.ai.orchestrator.AgentResultStatus;
import com.teamrefund.gre.ai.orchestrator.NextAction;
import com.teamrefund.gre.ai.orchestrator.OrchestratorDecision;
import com.teamrefund.gre.ai.orchestrator.OrchestratorState;
import com.teamrefund.gre.ai.orchestrator.OrchestratorToolContext;
import com.teamrefund.gre.ai.policy.PolicySearchStatus;
import com.teamrefund.gre.exception.AgentException;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.exception.ErrorCode;
import com.teamrefund.gre.exception.OrchestratorFailure;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 현재 도구 연결 범위와 별개로 지휘자 전체 계약을 서비스 경계에서 검증합니다. */
@Service
public class OrchestratorValidationService {
  private static final Set<String> DRAFT_PURPOSES =
      Set.of(
          "REFUND_REQUEST", "PAYMENT_CORRECTION", "ADDITIONAL_INFORMATION", "FOLLOW_UP", "OTHER");

  public static OrchestratorToolContext requireToolContext(ToolContext context) {
    return OrchestratorToolContext.find(context)
        .orElseThrow(() -> new BusinessException(ErrorCode.FORBIDDEN));
  }

  public static List<Map<String, Object>> requireCompletedOutput(
      Map<String, Object> response, JsonMapper jsonMapper) {
    if (!"completed".equals(response.get("status"))) {
      throw AgentException.invalidResponse("Orchestrator response did not complete");
    }
    var output = response.get("output");
    if (!(output instanceof List<?>)) {
      throw AgentException.invalidResponse("Orchestrator response has no output");
    }
    return jsonMapper.convertValue(output, new TypeReference<List<Map<String, Object>>>() {});
  }

  /** 등록된 도구만 서버 컨텍스트로 실행합니다. 모델의 인수로 사용자·사건 범위를 바꾸지 않습니다. */
  public static String requireToolCallId(Object value) {
    if (!(value instanceof String callId) || callId.isBlank()) {
      throw AgentException.invalidResponse("Orchestrator tool call ID is required");
    }
    return callId;
  }

  public static String requireToolArguments(Object arguments, JsonMapper jsonMapper) {
    if (!(arguments instanceof String rawArguments)) {
      throw AgentException.invalidInput("arguments", "JSON_OBJECT_REQUIRED");
    }

    JsonNode input;
    try {
      input =
          jsonMapper
              .reader()
              .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
              .readTree(rawArguments);
    } catch (JacksonException exception) {
      throw AgentException.invalidInput("arguments", "INVALID_JSON");
    }
    if (input == null || !input.isObject()) {
      throw AgentException.invalidInput("arguments", "JSON_OBJECT_REQUIRED");
    }

    return rawArguments;
  }

  public void validateDecision(OrchestratorState state, OrchestratorDecision decision) {
    if (decision == null || decision.getNextAction() == null) {
      throw AgentException.invalidResponse("Orchestrator nextAction is required");
    }
    if (decision.getReason() == null || decision.getReason().isBlank()) {
      throw AgentException.invalidResponse("Orchestrator decision reason is empty");
    }
    if (decision.getSupportingEvidenceIds() != null
        && !state
            .getCaseContext()
            .getEvidenceIds()
            .containsAll(decision.getSupportingEvidenceIds())) {
      throw AgentException.invalidResponse("Decision cites unrelated evidence");
    }
  }

  /** 검토 완료와 초안 작성에 필요한 실제 도구 결과와 작성 목적을 확인합니다. */
  public void validateFinalAction(OrchestratorState state, OrchestratorDecision decision) {
    if (decision.getNextAction() == NextAction.REVIEW_POLICY) {
      throw AgentException.invalidResponse("Policy review cannot be the final Run action");
    }
    var review = state.getCaseReviewResult();
    var policy = state.getPolicyReviewResult();
    if (policy != null && policy.getSearchStatus() == PolicySearchStatus.FAILED) {
      throw new AgentException("POLICY_REVIEW_FAILED");
    }

    // 검토 완료를 제안하려면 두 검토 도구의 실제 결과가 모두 있어야 합니다.
    if (decision.getNextAction() == NextAction.FINISH_RUN && review == null) {
      throw AgentException.invalidResponse(
          "Cannot conclude review without calling the case review tool");
    }
    if (decision.getNextAction() == NextAction.FINISH_RUN && policy == null) {
      throw AgentException.invalidResponse(
          "Cannot conclude review without calling the policy tool");
    }

    if (decision.getNextAction() == NextAction.DRAFT_EMAIL
        && (review == null
            || policy == null
            || decision.getDraftPurpose() == null
            || !DRAFT_PURPOSES.contains(decision.getDraftPurpose()))) {
      throw AgentException.invalidResponse("Email drafting requires reviews and a valid purpose");
    }
  }

  public void requireSuccessfulCaseReview(OrchestratorState state) {
    var review = state.getCaseReviewResult();
    if (review == null || review.getStatus() == AgentResultStatus.COMPLETED) {
      return;
    }

    var code =
        OrchestratorFailure.isRetryable(review.getSafeErrorCode())
            ? review.getSafeErrorCode()
            : "CASE_REVIEW_FAILED";
    throw new AgentException(code);
  }

  public void validateGeneratedDraft(OrchestratorState state, EmailDraftResult draft) {
    if (draft == null
        || draft.getStatus() != AgentResultStatus.COMPLETED
        || draft.isClarificationRequired()) {
      throw new AgentException(OrchestratorFailure.EMAIL_DRAFT_GENERATION_FAILED);
    }
    requireSameCase(state.getCaseContext().getCaseId(), draft.getCaseId());
  }

  public void validateState(OrchestratorState state) {
    if (state == null
        || state.getRunId() == null
        || state.getCaseContext() == null
        || state.getCaseContext().getCaseId() == null) {
      throw new IllegalArgumentException("Run and case context are required");
    }
    Long caseId = state.getCaseContext().getCaseId();
    if (state.getCaseReviewResult() != null) {
      requireSameCase(caseId, state.getCaseReviewResult().getCaseId());
    }
    var evidenceIds = state.getCaseContext().getEvidenceIds();
    if (state.getEvidenceAnalysisResults() != null) {
      for (var result : state.getEvidenceAnalysisResults()) {
        if (result == null) {
          throw new IllegalArgumentException("Evidence result is required");
        }
        requireSameCase(caseId, result.getCaseId());
        if (evidenceIds == null || !evidenceIds.contains(result.getEvidenceId())) {
          throw new IllegalArgumentException(
              "Evidence result does not belong to this case context");
        }
      }
    }
    if (state.getPolicyReviewResult() != null) {
      requireSameCase(caseId, state.getPolicyReviewResult().getCaseId());
    }
    if (state.getEmailDraftResult() != null) {
      requireSameCase(caseId, state.getEmailDraftResult().getCaseId());
    }
    if (state.getReliefDocumentResult() != null) {
      requireSameCase(caseId, state.getReliefDocumentResult().getCaseId());
    }
  }

  private void requireSameCase(Long caseId, Long resultCaseId) {
    if (!Objects.equals(caseId, resultCaseId)) {
      throw new IllegalArgumentException("Agent result belongs to another case");
    }
  }
}
