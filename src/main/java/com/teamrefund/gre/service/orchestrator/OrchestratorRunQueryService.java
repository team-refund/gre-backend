package com.teamrefund.gre.service.orchestrator;

import com.teamrefund.gre.ai.orchestrator.AgentStepResult;
import com.teamrefund.gre.dao.orchestrator.OrchestratorRunDao;
import com.teamrefund.gre.entity.orchestrator.OrchestratorRun;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.exception.ErrorCode;
import java.util.Arrays;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class OrchestratorRunQueryService {
  private final OrchestratorRunDao orchestratorRunDao;
  private final OrchestratorStateService states;
  private final JsonMapper jsonMapper;

  public List<AgentStepResult> getSteps(OrchestratorRun run) {
    var live = states.getSteps(run.getId());
    if (!live.isEmpty() || run.getResultData() == null) {
      return live;
    }
    var snapshot = jsonMapper.readTree(run.getResultData()).path("steps");
    if (!snapshot.isArray()) {
      return List.of();
    }
    return Arrays.asList(jsonMapper.treeToValue(snapshot, AgentStepResult[].class));
  }

  public OrchestratorRun getRun(String loginId, long runId) {
    if (runId <= 0) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
    var run = orchestratorRunDao.findOwnedById(runId, loginId);
    if (run == null) {
      throw new BusinessException(ErrorCode.ORCHESTRATOR_RUN_NOT_FOUND);
    }
    return run;
  }
}
