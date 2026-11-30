package com.teamrefund.gre.service.analysis;

import com.teamrefund.gre.ai.analysis.CaseAnalysisResult;
import com.teamrefund.gre.ai.analysis.CaseAnalysisSource;
import com.teamrefund.gre.ai.orchestrator.AgentResultStatus;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/** AI 응답의 필수 항목과 출처 참조가 실제 조회 자료의 범위 안에 있는지 검증합니다. */
@Service
public class CaseAnalysisValidationService {
  public void validateResult(CaseAnalysisSource source, CaseAnalysisResult result) {
    if (result == null
        || !source.getCaseContext().getCaseId().equals(result.getCaseId())
        || result.getStatus() != AgentResultStatus.COMPLETED
        || result.getSummary() == null
        || result.getSummary().isBlank()
        || result.getSafeErrorCode() != null
        || result.getVerifiedFacts() == null
        || result.getReviewedMessageIds() == null
        || result.getReviewedEvidenceIds() == null
        || result.getMissingInformation() == null
        || result.getUncertainties() == null) {
      throw new IllegalStateException("Invalid case analysis response");
    }
    var context = source.getCaseContext();
    if (!context.getRelatedMessageIds().containsAll(result.getReviewedMessageIds())
        || !context.getEvidenceIds().containsAll(result.getReviewedEvidenceIds())) {
      throw new IllegalStateException("Analysis cites material outside the supplied case");
    }
    Set<String> answerIds =
        source.getAnswers().stream()
            .map(item -> item.getInteractionId().toString())
            .collect(Collectors.toSet());
    Set<String> emailIds =
        context.getRelatedMessageIds().stream().map(Object::toString).collect(Collectors.toSet());
    Set<String> evidenceIds =
        context.getEvidenceIds().stream().map(Object::toString).collect(Collectors.toSet());
    for (var fact : result.getVerifiedFacts()) {
      if (fact == null
          || fact.getField() == null
          || fact.getField().isBlank()
          || fact.getValue() == null
          || fact.getSourceType() == null
          || fact.getSourceId() == null) {
        throw new IllegalStateException("Analysis fact is missing its provenance");
      }
      boolean knownSource =
          switch (fact.getSourceType()) {
            case "CASE" -> context.getCaseId().toString().equals(fact.getSourceId());
            case "EMAIL" -> emailIds.contains(fact.getSourceId());
            case "EVIDENCE" -> evidenceIds.contains(fact.getSourceId());
            case "CASE_INTERACTION" -> answerIds.contains(fact.getSourceId());
            default -> false;
          };
      if (!knownSource) {
        throw new IllegalStateException("Unknown analysis source");
      }
    }
  }
}
