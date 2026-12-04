package com.teamrefund.gre.tool.review;

import com.teamrefund.gre.ai.orchestrator.AgentResultStatus;
import com.teamrefund.gre.ai.review.CaseReviewRequest;
import com.teamrefund.gre.ai.review.CaseReviewResult;
import com.teamrefund.gre.exception.OrchestratorFailure;
import com.teamrefund.gre.service.orchestrator.execution.OrchestratorValidationService;
import com.teamrefund.gre.service.review.CaseReviewService;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.stereotype.Component;

/** 지휘자가 서버에서 제공한 사용자·Run·사건 범위 안에서만 호출하는 읽기 전용 도구입니다. */
@Component
@RequiredArgsConstructor
public class CaseReviewTools {
  private static final String TASK = "case-review";
  private final CaseReviewService service;

  @Tool(
      name = "review_case",
      description = "현재 사건의 DB 정보와 저장된 이메일·증빙 설명을 정리합니다. 상태 변경이나 메일 발송은 수행하지 않습니다.")
  public CaseReviewResult reviewCase(ToolContext context) {
    var scope = OrchestratorValidationService.requireToolContext(context);
    scope.checkCancellation();
    var state = scope.getState();
    if (state.getCaseReviewResult() != null) {
      return state.getCaseReviewResult();
    }
    var attempts = scope.getAttempts();
    attempts.requireAvailable(TASK);
    attempts.recordExecution();
    var request = new CaseReviewRequest(scope.getCaseReviewExecution(), null);
    var analyses = state.getEvidenceAnalysisResults();
    var result =
        analyses == null || analyses.isEmpty()
            ? service.review(scope.getLoginId(), request, scope.getProgress())
            : service.review(scope.getLoginId(), request, scope.getProgress(), analyses);
    scope.checkCancellation();
    if (result.getStatus() != AgentResultStatus.COMPLETED) {
      var code = result.getSafeErrorCode();
      throw attempts.recordFailure(
          TASK,
          code == null ? "CASE_REVIEW_FAILED" : code,
          OrchestratorFailure.AI_REQUEST_FAILED.equals(code));
    }
    attempts.clearFailure(TASK);
    scope.acceptCaseReviewResult(result);
    return result;
  }
}
