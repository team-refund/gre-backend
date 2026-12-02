package com.teamrefund.gre.service.orchestrator.policy;

import com.teamrefund.gre.ai.PolicyReviewAgent;
import com.teamrefund.gre.ai.orchestrator.AgentExecutionContext;
import com.teamrefund.gre.ai.policy.PolicyReviewResult;
import com.teamrefund.gre.dao.cases.CaseDao;
import com.teamrefund.gre.dao.orchestrator.OrchestratorRunDao;
import com.teamrefund.gre.dto.response.policy.PolicyRagResponse;
import com.teamrefund.gre.exception.OrchestratorRunCancelledException;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 모델 호출과 분리된 저장 트랜잭션입니다. 요구사항 변경과 동일한 순서로 잠금을 획득합니다. */
@Service
@RequiredArgsConstructor
public class OrchestratorPolicyPersistenceService {
  private final CaseDao cases;
  private final OrchestratorRunDao runs;
  private final PolicyReviewAgent agent;

  @Transactional
  public PolicyReviewResult save(PolicyRagResponse response, AgentExecutionContext execution) {
    var refundCase = cases.findById(execution.getCaseId());
    if (refundCase == null
        || cases.lockByIdAndUserId(refundCase.getId(), refundCase.getUserId()) == null) {
      throw new IllegalStateException("Policy case does not exist");
    }
    var run = runs.lockById(execution.getRunId());
    if (run == null || !Objects.equals(run.getCaseId(), execution.getCaseId())) {
      throw new IllegalStateException("Policy run and case do not match");
    }
    if ("CANCELLED".equals(run.getOrchestratorRunsStatus())) {
      throw new OrchestratorRunCancelledException(run.getId());
    }
    if (!"PROCESSING".equals(run.getOrchestratorRunsStatus())) {
      throw new IllegalStateException("Policy run is not processing");
    }
    return agent.saveReviewResult(response, execution.getCaseId());
  }
}
