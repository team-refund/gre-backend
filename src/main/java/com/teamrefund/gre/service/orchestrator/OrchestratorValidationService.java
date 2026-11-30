package com.teamrefund.gre.service.orchestrator;

import com.teamrefund.gre.ai.orchestrator.NextAction;
import com.teamrefund.gre.ai.orchestrator.OrchestratorDecision;
import com.teamrefund.gre.ai.orchestrator.OrchestratorState;
import com.teamrefund.gre.ai.policy.PolicyReviewRequest;
import java.util.Objects;
import org.springframework.stereotype.Service;

/**
 * Validates AI contracts at service execution boundaries, including objects changed through
 * setters.
 */
@Service
public class OrchestratorValidationService {
  public void validateDecision(OrchestratorState state, OrchestratorDecision decision) {
    if (decision == null
        || decision.getNextAction() == null
        || decision.getReason() == null
        || decision.getReason().isBlank()
        || decision.getDraftPurpose() != null
        || (decision.getNextAction() != NextAction.REQUEST_USER_INFO
            && decision.getNextAction() != NextAction.FINISH_RUN)) {
      throw new IllegalArgumentException("Unsupported orchestrator decision");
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
            || decision.getRequiredInformation().isEmpty())) {
      throw new IllegalArgumentException("Questions are required");
    }
    if (decision.getNextAction() == NextAction.FINISH_RUN
        && decision.getRequiredInformation() != null
        && !decision.getRequiredInformation().isEmpty()) {
      throw new IllegalArgumentException("Unexpected questions");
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
    if (state.getCaseAnalysisResult() != null) {
      requireSameCase(caseId, state.getCaseAnalysisResult().getCaseId());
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
