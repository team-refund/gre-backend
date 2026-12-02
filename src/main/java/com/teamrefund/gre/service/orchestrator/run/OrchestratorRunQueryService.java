package com.teamrefund.gre.service.orchestrator.run;

import com.teamrefund.gre.ai.orchestrator.AgentStepResult;
import com.teamrefund.gre.dao.orchestrator.OrchestratorRunDao;
import com.teamrefund.gre.entity.orchestrator.OrchestratorRun;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.exception.ErrorCode;
import com.teamrefund.gre.service.orchestrator.context.OrchestratorStateService;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** 소유권을 검증해 Run을 조회하고 메모리 또는 저장된 JSON에서 단계 상태를 복원합니다. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class OrchestratorRunQueryService {
  private final OrchestratorRunDao orchestratorRunDao;
  private final OrchestratorStateService states;
  private final JsonMapper jsonMapper;

  public String getCaseSummary(OrchestratorRun run) {
    if (!"COMPLETED".equals(run.getOrchestratorRunsStatus()) || run.getResultData() == null) {
      return null;
    }

    // 완료된 Run의 저장 결과에서 화면에 표시할 사건 요약을 꺼냅니다.
    var snapshot = readSnapshot(run);
    if (!(snapshot.get("result") instanceof Map<?, ?> result)
        || !(result.get("caseReviewResult") instanceof Map<?, ?> review)) {
      return null;
    }
    return review.get("summary") instanceof String summary ? summary : null;
  }

  public List<AgentStepResult> getSteps(OrchestratorRun run) {
    // 실행 중에는 메모리의 최신 단계를 우선하고, 종료 후에는 DB 스냅샷을 사용합니다.
    var live = states.getSteps(run.getId());
    if (!live.isEmpty() || run.getResultData() == null) {
      return applyCancellation(run, live);
    }
    // 메모리 상태가 없으면 DB에 저장한 단계 배열을 복원합니다.
    if (!(readSnapshot(run).get("steps") instanceof List<?> steps)) {
      return List.of();
    }

    return applyCancellation(
        run, jsonMapper.convertValue(steps, new TypeReference<List<AgentStepResult>>() {}));
  }

  private Map<String, Object> readSnapshot(OrchestratorRun run) {
    var snapshot =
        jsonMapper.readValue(run.getResultData(), new TypeReference<Map<String, Object>>() {});
    return snapshot == null ? Map.of() : snapshot;
  }

  private List<AgentStepResult> applyCancellation(
      OrchestratorRun run, List<AgentStepResult> steps) {
    if (!"CANCELLED".equals(run.getOrchestratorRunsStatus())) {
      return steps;
    }
    return steps.stream()
        .map(
            step ->
                "PROCESSING".equals(step.getStatus())
                    ? new AgentStepResult(
                        step.getStepId(),
                        step.getParentStepId(),
                        step.getAgentOrTool(),
                        step.getLabel(),
                        "CANCELLED",
                        "새 요청으로 대체되어 실행을 중단했습니다.",
                        null)
                    : step)
        .toList();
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
