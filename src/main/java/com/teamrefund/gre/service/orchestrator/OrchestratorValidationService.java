package com.teamrefund.gre.service.orchestrator;

import com.teamrefund.gre.ai.orchestrator.NextAction;
import com.teamrefund.gre.ai.orchestrator.OrchestratorDecision;
import com.teamrefund.gre.ai.orchestrator.OrchestratorState;
import com.teamrefund.gre.ai.policy.PolicyReviewRequest;
import com.teamrefund.gre.exception.AiResponseException;
import java.util.Objects;
import org.springframework.stereotype.Service;

/** 현재 도구 연결 범위와 별개로 지휘자 전체 계약을 서비스 경계에서 검증합니다. */
@Service
public class OrchestratorValidationService {
  public void validateDecision(OrchestratorState state, OrchestratorDecision decision) {
    if (decision == null || decision.getNextAction() == null) {
      throw new AiResponseException("Orchestrator nextAction is required");
    }
    if (decision.getReason() == null || decision.getReason().isBlank()) {
      throw new AiResponseException("Orchestrator decision reason is empty");
    }
    if (decision.getSupportingEvidenceIds() != null
        && !state
            .getCaseContext()
            .getEvidenceIds()
            .containsAll(decision.getSupportingEvidenceIds())) {
      throw new IllegalArgumentException("Decision cites unrelated evidence");
    }
    if (decision.getNextAction() == NextAction.REQUEST_USER_INFO
        && (decision.getRequiredInformation() == null
            || decision.getRequiredInformation().size() != 1)) {
      throw new AiResponseException("Exactly one question is required");
    }
    if (decision.getNextAction() != NextAction.REQUEST_USER_INFO
        && decision.getRequiredInformation() != null
        && !decision.getRequiredInformation().isEmpty()) {
      throw new AiResponseException("Unexpected questions");
    }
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

  public void validatePolicyReviewRequest(PolicyReviewRequest request) {
    if (request == null
        || request.getCaseAnalysis() == null
        || request.getCaseAnalysis().isBlank()
        || request.getPlatform() == null
        || request.getPlatform().isBlank()) {
      throw new IllegalArgumentException("Case analysis and platform are required");
    }
  }

  private void requireSameCase(Long caseId, Long resultCaseId) {
    if (!Objects.equals(caseId, resultCaseId)) {
      throw new IllegalArgumentException("Agent result belongs to another case");
    }
  }
}
