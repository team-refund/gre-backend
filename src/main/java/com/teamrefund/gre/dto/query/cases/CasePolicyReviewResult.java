package com.teamrefund.gre.dto.query.cases;

import com.teamrefund.gre.ai.policy.PolicyReviewResult;
import com.teamrefund.gre.entity.orchestrator.OrchestratorRun;
import lombok.AllArgsConstructor;
import lombok.Data;

/** 선택한 Run과 그 Run에 저장된 정책 결과입니다. 이전 실행 결과로 대체하지 않습니다. */
@Data
@AllArgsConstructor
public class CasePolicyReviewResult {
  private OrchestratorRun run;
  private PolicyReviewResult review;
}
