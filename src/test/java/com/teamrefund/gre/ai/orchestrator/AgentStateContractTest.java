package com.teamrefund.gre.ai.orchestrator;

import static org.assertj.core.api.Assertions.assertThat;

import com.teamrefund.gre.ai.analysis.EvidenceAnalysisRequest;
import com.teamrefund.gre.ai.analysis.EvidenceAnalysisResult;
import com.teamrefund.gre.ai.email.EmailDraftRequest;
import com.teamrefund.gre.ai.email.EmailDraftResult;
import com.teamrefund.gre.ai.policy.ClauseReview;
import com.teamrefund.gre.ai.policy.PolicyApplicability;
import com.teamrefund.gre.ai.policy.PolicyClause;
import com.teamrefund.gre.ai.policy.PolicyReviewRequest;
import com.teamrefund.gre.ai.policy.PolicyReviewResult;
import com.teamrefund.gre.ai.policy.PolicySearchStatus;
import com.teamrefund.gre.ai.relief.ReliefDocumentRequest;
import com.teamrefund.gre.ai.relief.ReliefDocumentResult;
import com.teamrefund.gre.ai.review.CaseReviewRequest;
import com.teamrefund.gre.ai.review.CaseReviewResult;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.json.JsonMapper;

class AgentStateContractTest {
  private final JsonMapper json = JsonMapper.builder().build();

  @Test
  void readsLegacyCaseAnalysisResultAndWritesCaseReviewResult() {
    var state =
        json.readValue(
            """
            {"runId":11,"caseAnalysisResult":{"caseId":7,"status":"COMPLETED",
            "summary":"Review","verifiedFacts":[],"reviewedMessageIds":[],
            "reviewedEvidenceIds":[],"missingInformation":[],"uncertainties":[]}}
            """,
            OrchestratorState.class);
    assertThat(state.getCaseReviewResult().getCaseId()).isEqualTo(7L);
    var serialized = json.valueToTree(state);
    assertThat(serialized.has("caseReviewResult")).isTrue();
    assertThat(serialized.has("caseAnalysisResult")).isFalse();
  }

  @Test
  void requestMatchesRemotePolicyServiceInputs() {
    var request = new PolicyReviewRequest("Structured case analysis", "ebay");
    var node = json.valueToTree(request);
    assertThat(node.size()).isEqualTo(2);
    assertThat(node.path("caseAnalysis").asString()).isEqualTo("Structured case analysis");
    assertThat(node.path("platform").asString()).isEqualTo("ebay");
    assertThat(json.readValue(node.toString(), PolicyReviewRequest.class)).isEqualTo(request);
  }

  @Test
  void remotePolicyPayloadPreservesTextGapsAndUncertainReview() {
    var raw =
        """
        {"caseId":7,"policyRagResultId":21,"searchStatus":"EVIDENCE_INSUFFICIENT",
         "searchNote":"Need return date",
         "clauses":[{"chunkId":"chunk-1","policyName":"Returns",
           "originalTextEn":"Original text","officialUrl":"https://example.com/policy"}],
         "reviews":[{"chunkId":"chunk-1","applicability":"UNCERTAIN",
           "reason":"Missing date","missingInformation":"Return date and receipt"}],
         "evidenceGaps":"Return receipt required","similarityScores":[0.85]}
        """;
    var result = json.readValue(raw, PolicyReviewResult.class);
    assertThat(result.getCaseId()).isEqualTo(7L);
    assertThat(result.getPolicyRagResultId()).isEqualTo(21L);
    assertThat(result.getReviews().getFirst().getApplicability())
        .isEqualTo(PolicyApplicability.UNCERTAIN);
    assertThat(result.getReviews().getFirst().getMissingInformation())
        .isEqualTo("Return date and receipt");
    assertThat(result.getEvidenceGaps()).isEqualTo("Return receipt required");
    assertThat(json.readValue(json.writeValueAsString(result), PolicyReviewResult.class))
        .isEqualTo(result);
  }

  @ParameterizedTest
  @EnumSource(PolicySearchStatus.class)
  void supportsRemoteSearchStatuses(PolicySearchStatus status) {
    var result =
        new PolicyReviewResult(7L, null, status, null, List.of(), List.of(), null, List.of());
    assertThat(
            json.readValue(json.writeValueAsString(result), PolicyReviewResult.class)
                .getSearchStatus())
        .isEqualTo(status);
  }

  @Test
  void stateKeepsCombinedPolicyResultAcrossJsonRoundTrip() {
    var context =
        new CaseContext(
            7L,
            "ANALYZING",
            "REFUND_DELAY",
            "Store",
            "example.com",
            "ORDER-1",
            null,
            129000L,
            "Refund",
            List.of(),
            List.of(9L),
            List.of(10L));
    var result =
        new PolicyReviewResult(
            7L,
            21L,
            PolicySearchStatus.EVIDENCE_INSUFFICIENT,
            "Need receipt",
            List.of(
                new PolicyClause(
                    "chunk-1", "Returns", "Original text", "https://example.com/policy")),
            List.of(
                new ClauseReview(
                    "chunk-1", PolicyApplicability.UNCERTAIN, "Missing receipt", "Receipt")),
            "Receipt",
            List.of(0.85));
    var state =
        OrchestratorState.builder()
            .runId(11L)
            .triggerType("CASE_CREATED")
            .caseContext(context)
            .policyReviewResult(result)
            .build();
    assertThat(json.readValue(json.writeValueAsString(state), OrchestratorState.class))
        .isEqualTo(state);
    assertThat(json.valueToTree(state).has("policySearchResult")).isFalse();
    assertThat(
            json.valueToTree(state).path("caseContext").path("paymentAmountKrw").isIntegralNumber())
        .isTrue();
  }

  @Test
  void typedDecisionFeedsExistingCompletionContract() {
    var question = new RequiredInformation("receipt", "Receipt?", "FILE_UPLOAD", List.of(), true);
    var decision =
        new OrchestratorDecision(
            NextAction.REQUEST_USER_INFO, "Need receipt", List.of(), List.of(question), null);
    var result = new OrchestratorEngine.Result(decision, "{}");
    assertThat(result.getNextAction()).isEqualTo("REQUEST_USER_INFO");
    assertThat(result.getRequiredInformation()).containsExactly(question);
  }

  @Test
  void progressJsonRemainsReadableWithAgentIdentity() {
    var step =
        new AgentStepResult(
            "analysis", null, "CASE_REVIEW", "Analysis", "COMPLETED", "Summary", null);
    assertThat(json.readValue(json.writeValueAsString(step), AgentStepResult.class))
        .isEqualTo(step);
    var legacy =
        "{\"stepId\":\"analysis\",\"parentStepId\":null,\"label\":\"Analysis\",\"status\":\"COMPLETED\",\"summary\":\"Summary\",\"safeErrorCode\":null}";
    assertThat(json.readValue(legacy, AgentStepResult.class).getAgentOrTool()).isNull();
  }

  static Stream<Object> nonPolicyPayloads() {
    var context =
        new CaseContext(
            7L,
            "ANALYZING",
            "REFUND_DELAY",
            "Store",
            "example.com",
            "ORDER-1",
            null,
            129000L,
            "Refund",
            List.of(),
            List.of(9L),
            List.of(10L));
    var execution = new AgentExecutionContext(11L, 7L, "analysis", null);
    return Stream.of(
        new CaseReviewRequest(execution, context),
        new CaseReviewResult(
            7L,
            AgentResultStatus.COMPLETED,
            "Summary",
            List.of(),
            List.of(10L),
            List.of(9L),
            List.of(),
            List.of(),
            null),
        new EvidenceAnalysisRequest(execution, context, List.of(9L)),
        new EvidenceAnalysisResult(
            7L,
            9L,
            AgentResultStatus.FAILED,
            "Unreadable",
            List.of(),
            List.of("Receipt"),
            "EVIDENCE_UNREADABLE"),
        new EmailDraftRequest(
            execution,
            context,
            null,
            null,
            "REFUND_REQUEST",
            "support@example.com",
            "en",
            List.of(9L)),
        new EmailDraftResult(
            7L,
            AgentResultStatus.COMPLETED,
            "REFUND_REQUEST",
            "support@example.com",
            "Refund",
            "Body",
            List.of(9L),
            "Summary",
            List.of(),
            null),
        new ReliefDocumentRequest(execution, context, null, null, List.of(9L)),
        new ReliefDocumentResult(
            7L,
            AgentResultStatus.COMPLETED,
            "Complaint",
            "Content",
            List.of(9L),
            List.of(10L),
            List.of(),
            "Summary",
            null));
  }

  @ParameterizedTest
  @MethodSource("nonPolicyPayloads")
  void otherAgentPayloadsRemainJsonCompatible(Object payload) {
    assertThat(json.readValue(json.writeValueAsString(payload), payload.getClass()))
        .isEqualTo(payload);
  }
}
