package com.teamrefund.gre.service.orchestrator.policy;

import com.teamrefund.gre.ai.PolicyReviewAgent;
import com.teamrefund.gre.ai.orchestrator.AgentExecutionContext;
import com.teamrefund.gre.ai.orchestrator.AgentResultStatus;
import com.teamrefund.gre.ai.orchestrator.OrchestratorState;
import com.teamrefund.gre.ai.policy.PolicyReviewResult;
import com.teamrefund.gre.ai.policy.PolicySearchStatus;
import com.teamrefund.gre.exception.OrchestratorExecutionException;
import com.teamrefund.gre.exception.OrchestratorFailure;
import com.teamrefund.gre.exception.OrchestratorRunCancelledException;
import com.teamrefund.gre.service.orchestrator.context.OrchestratorContextService;
import com.teamrefund.gre.service.orchestrator.execution.OrchestratorValidationService;
import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/** 서버가 보유한 사건 검토 결과로 정책 입력을 만들고 실제 저장 결과를 지휘자에게 전달합니다. */
@Service
@RequiredArgsConstructor
@Slf4j
public class OrchestratorPolicyService {
  private static final Set<String> EBAY_DOMAINS =
      Set.of(
          "ebay.com",
          "ebay.co.uk",
          "ebay.de",
          "ebay.fr",
          "ebay.ca",
          "ebay.com.au",
          "ebay.it",
          "ebay.es",
          "ebay.ie",
          "ebay.at",
          "ebay.ch",
          "ebay.be",
          "ebay.nl",
          "ebay.pl");
  private final PolicyReviewAgent agent;
  private final OrchestratorContextService contexts;
  private final OrchestratorValidationService validation;
  private final JsonMapper json;
  private final OrchestratorPolicyPersistenceService persistence;

  public PolicyReviewResult review(OrchestratorState state) {
    validation.validateState(state);
    contexts.requireLoginId(state);
    var review = state.getCaseReviewResult();
    if (review == null || review.getStatus() != AgentResultStatus.COMPLETED) {
      throw new IllegalStateException("Case review must complete before policy review");
    }
    long caseId = state.getCaseContext().getCaseId();
    long startedAt = System.nanoTime();
    log.info("정책 검토 시작. runId={}, caseId={}", state.getRunId(), caseId);
    if (!supportsSite(state.getCaseContext().getPurchaseSite())) {
      log.info(
          "정책 검토 생략. runId={}, caseId={}, status=NOT_ASSESSED, reason=UNSUPPORTED_SITE",
          state.getRunId(),
          caseId);
      return result(
          caseId,
          PolicySearchStatus.NOT_ASSESSED,
          "현재 정책 검색은 eBay만 지원하므로 해당 구매 사이트의 정책은 검토하지 않았습니다.");
    }
    boolean saving = false;
    try {
      var execution =
          new AgentExecutionContext(state.getRunId(), caseId, "policy-review", "orchestrator");
      var response = agent.reviewPolicy(json.writeValueAsString(review));
      saving = true;
      var result = persistence.save(response, execution);
      if (result == null
          || !Objects.equals(result.getCaseId(), caseId)
          || result.getPolicyRagResultId() == null
          || result.getSearchStatus() == null) {
        throw new IllegalStateException("Policy result was not saved for this case");
      }
      log.info(
          "정책 검토 완료. runId={}, caseId={}, policyRagResultId={}, status={}, elapsedMs={}",
          state.getRunId(),
          caseId,
          result.getPolicyRagResultId(),
          result.getSearchStatus(),
          (System.nanoTime() - startedAt) / 1_000_000);
      return result;
    } catch (OrchestratorRunCancelledException exception) {
      throw exception;
    } catch (RuntimeException exception) {
      // 저장이 시작된 뒤의 오류는 도구를 다시 실행할 수 없는 실패로 처리합니다.
      log.warn(
          "Policy review failed. runId={}, caseId={}, errorType={}",
          state.getRunId(),
          caseId,
          exception.getClass().getSimpleName());
      var code = OrchestratorFailure.classify(exception, "POLICY_REVIEW_FAILED");
      if (!saving && OrchestratorFailure.AI_REQUEST_FAILED.equals(code)) {
        throw new OrchestratorExecutionException(code, exception);
      }
      return result(caseId, PolicySearchStatus.FAILED, "정책 검토를 완료하지 못했습니다.");
    }
  }

  private boolean supportsSite(String site) {
    if (site == null) {
      return false;
    }
    try {
      var host = URI.create(site.contains("://") ? site : "https://" + site).getHost();
      if (host == null) {
        return false;
      }
      var normalized = host.toLowerCase(Locale.ROOT);
      return EBAY_DOMAINS.stream()
          .anyMatch(domain -> normalized.equals(domain) || normalized.endsWith("." + domain));
    } catch (IllegalArgumentException exception) {
      return false;
    }
  }

  private PolicyReviewResult result(long caseId, PolicySearchStatus status, String note) {
    return new PolicyReviewResult(
        caseId, null, status, note, List.of(), List.of(), null, List.of());
  }
}
