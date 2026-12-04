package com.teamrefund.gre.service.orchestrator.run;

import com.teamrefund.gre.ai.orchestrator.AgentStepResult;
import com.teamrefund.gre.dao.orchestrator.OrchestratorRunDao;
import com.teamrefund.gre.dto.response.orchestrator.CaseSummarySourceResponse;
import com.teamrefund.gre.entity.orchestrator.OrchestratorRun;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.exception.ErrorCode;
import com.teamrefund.gre.service.orchestrator.context.OrchestratorStateService;
import java.util.LinkedHashSet;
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
    return getCaseReview(run).get("summary") instanceof String summary ? summary : null;
  }

  public String getDecisionReason(OrchestratorRun run) {
    if ("COMPLETED".equals(run.getOrchestratorRunsStatus())
        && run.getResultData() != null
        && readSnapshot(run).get("result") instanceof Map<?, ?> result
        && result.get("decision") instanceof Map<?, ?> decision
        && decision.get("reason") instanceof String reason) {
      return reason;
    }
    return null;
  }

  public List<CaseSummarySourceResponse> getCaseSummarySources(OrchestratorRun run) {
    if (!(getCaseReview(run).get("verifiedFacts") instanceof List<?> facts)) {
      return List.of();
    }
    var sources = new LinkedHashSet<CaseSummarySourceResponse>();
    for (var value : facts) {
      if (value instanceof Map<?, ?> fact
          && fact.get("sourceType") instanceof String type
          && ("EMAIL".equals(type) || "EVIDENCE".equals(type))
          && fact.get("sourceId") instanceof String id
          && id.matches("[1-9][0-9]{0,18}")) {
        sources.add(new CaseSummarySourceResponse(type, id));
      }
    }
    return List.copyOf(sources);
  }

  private Map<?, ?> getCaseReview(OrchestratorRun run) {
    if ("COMPLETED".equals(run.getOrchestratorRunsStatus())
        && run.getResultData() != null
        && readSnapshot(run).get("result") instanceof Map<?, ?> result
        && result.get("caseReviewResult") instanceof Map<?, ?> review) {
      return review;
    }
    return Map.of();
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
