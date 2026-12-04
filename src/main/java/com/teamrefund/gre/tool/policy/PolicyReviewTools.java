package com.teamrefund.gre.tool.policy;

import com.teamrefund.gre.ai.orchestrator.AgentResultStatus;
import com.teamrefund.gre.ai.orchestrator.AgentStepResult;
import com.teamrefund.gre.ai.policy.PolicyReviewResult;
import com.teamrefund.gre.ai.policy.PolicySearchStatus;
import com.teamrefund.gre.exception.OrchestratorExecutionException;
import com.teamrefund.gre.exception.OrchestratorFailure;
import com.teamrefund.gre.exception.OrchestratorToolFailureException;
import com.teamrefund.gre.service.orchestrator.execution.OrchestratorValidationService;
import com.teamrefund.gre.service.orchestrator.policy.OrchestratorPolicyService;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.stereotype.Component;

/** 사건·분석 내용은 모델 인수가 아닌 서버의 현재 Run 상태에서 가져옵니다. */
@Component
@RequiredArgsConstructor
@Slf4j
public class PolicyReviewTools {
  private static final String TASK = "policy-review";
  private final OrchestratorPolicyService service;

  @Tool(
      name = "review_policy",
      description =
          "사건 검토 성공 후 호출합니다. 현재 사건 검토 결과로 공식 정책을 검색하고 적용 여부를 검토·저장합니다. eBay 이외 사이트는 미평가로 반환합니다. 이메일은 발송하지 않습니다.")
  public PolicyReviewResult reviewPolicy(ToolContext context) {
    var scope = OrchestratorValidationService.requireToolContext(context);
    scope.checkCancellation();
    var state = scope.getState();
    // 동일한 사건 검토 결과로 정책을 다시 저장하지 않습니다.
    if (state.getPolicyReviewResult() != null) {
      log.info(
          "기존 정책 결과 반환. runId={}, policyRagResultId={}, status={}",
          state.getRunId(),
          state.getPolicyReviewResult().getPolicyRagResultId(),
          state.getPolicyReviewResult().getSearchStatus());
      return state.getPolicyReviewResult();
    }
    if (state.getCaseReviewResult() == null
        || state.getCaseReviewResult().getStatus() != AgentResultStatus.COMPLETED) {
      throw new OrchestratorToolFailureException("CASE_REVIEW_REQUIRED", 0);
    }
    var attempts = scope.getAttempts();
    attempts.requireAvailable(TASK);
    attempts.recordExecution();
    var progress = scope.getProgress();
    publish(progress, "PROCESSING", "구매 사이트의 공식 정책에서 적용 조건과 반품·환불 절차를 찾고 있습니다.", null);
    PolicyReviewResult result;
    try {
      result = service.review(state);
    } catch (OrchestratorExecutionException exception) {
      var code = exception.getSafeErrorCode();
      publish(progress, "FAILED", "정책 검토에 실패했습니다.", code);
      throw attempts.recordFailure(TASK, code, OrchestratorFailure.AI_REQUEST_FAILED.equals(code));
    }
    scope.checkCancellation();
    if (result.getSearchStatus() == PolicySearchStatus.FAILED) {
      publish(progress, "FAILED", "정책 검토에 실패했습니다.", "POLICY_REVIEW_FAILED");
      throw attempts.recordFailure(TASK, "POLICY_REVIEW_FAILED", false);
    }
    attempts.clearFailure(TASK);
    state.setPolicyReviewResult(result);
    var message =
        switch (result.getSearchStatus()) {
          case EVIDENCE_SUFFICIENT -> "관련 정책과 적용 조건을 확인했습니다.";
          case EVIDENCE_INSUFFICIENT -> "관련 정책은 찾았지만, 이 사건에 적용되는지 판단할 근거가 부족합니다.";
          case POLICY_NOT_FOUND -> "사건에 적용할 수 있는 공식 정책 근거를 찾지 못했습니다.";
          case NOT_ASSESSED -> "구매 사이트의 정책은 이번 실행에서 평가하지 않았습니다.";
          case FAILED ->
              throw new IllegalStateException("Failed policy review cannot be completed");
        };
    publish(progress, "COMPLETED", message, null);
    return result;
  }

  private void publish(
      Consumer<AgentStepResult> progress, String status, String summary, String code) {
    progress.accept(
        new AgentStepResult(
            "policy-review", "orchestrator", "POLICY_REVIEW", "정책 검토", status, summary, code));
  }
}
