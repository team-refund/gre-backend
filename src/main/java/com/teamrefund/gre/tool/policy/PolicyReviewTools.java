package com.teamrefund.gre.tool.policy;

import com.teamrefund.gre.ai.orchestrator.AgentStepResult;
import com.teamrefund.gre.ai.orchestrator.OrchestratorState;
import com.teamrefund.gre.ai.policy.PolicyReviewResult;
import com.teamrefund.gre.ai.policy.PolicySearchStatus;
import com.teamrefund.gre.service.orchestrator.policy.OrchestratorPolicyService;
import com.teamrefund.gre.tool.review.CaseReviewTools;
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
  public static final String STATE = "orchestratorState";
  private final OrchestratorPolicyService service;

  @Tool(
      name = "review_policy",
      description =
          "사건 검토 성공 후 호출합니다. 현재 사건 검토 결과로 공식 정책을 검색하고 적용 여부를 검토·저장합니다. eBay 이외 사이트는 미평가로 반환합니다. 이메일은 발송하지 않습니다.")
  public PolicyReviewResult reviewPolicy(ToolContext context) {
    CaseReviewTools.checkCancellation(context);
    var state = (OrchestratorState) context.getContext().get(STATE);
    // 같은 Run에서 이미 완료한 정책 검토는 다시 저장하지 않습니다. FAILED도 반복 호출하지 않습니다.
    if (state.getPolicyReviewResult() != null) {
      log.info(
          "기존 정책 결과 반환. runId={}, policyRagResultId={}, status={}",
          state.getRunId(),
          state.getPolicyReviewResult().getPolicyRagResultId(),
          state.getPolicyReviewResult().getSearchStatus());
      return state.getPolicyReviewResult();
    }
    var progress = (CaseReviewTools.Progress) context.getContext().get(CaseReviewTools.PROGRESS);
    publish(progress, "PROCESSING", "공식 정책을 검색하고 적용 조건을 검토하고 있습니다.", null);
    var result = service.review(state);
    CaseReviewTools.checkCancellation(context);
    state.setPolicyReviewResult(result);
    boolean failed = result.getSearchStatus() == PolicySearchStatus.FAILED;
    publish(
        progress,
        failed ? "FAILED" : "COMPLETED",
        failed ? "정책 검토에 실패했습니다." : "정책 검토 결과를 정리했습니다.",
        failed ? "POLICY_REVIEW_FAILED" : null);
    return result;
  }

  private void publish(
      CaseReviewTools.Progress progress, String status, String summary, String code) {
    progress.accept(
        new AgentStepResult(
            "policy-review", "orchestrator", "POLICY_REVIEW", "정책 검토", status, summary, code));
  }
}
