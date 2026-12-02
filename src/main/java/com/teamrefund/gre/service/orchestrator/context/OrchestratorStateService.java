package com.teamrefund.gre.service.orchestrator.context;

import com.teamrefund.gre.ai.orchestrator.AgentStepResult;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Service;

/** Run별 단계의 최신 상태를 메모리에서 관리합니다. DB 저장과 SSE 전송은 Worker가 담당합니다. */
@Service
public class OrchestratorStateService {
  private final Map<Long, Map<String, AgentStepResult>> steps = new ConcurrentHashMap<>();

  public void start(long runId) {
    // 다른 Run의 진행 상태와 섞이지 않도록 Run별 저장 공간을 만듭니다.
    steps.put(runId, new LinkedHashMap<>());
  }

  public void update(long runId, AgentStepResult step) {
    // 동일한 stepId는 최신 결과로 교체하고 처음 등록된 단계 순서를 유지합니다.
    var runSteps = steps.get(runId);
    if (runSteps == null || step == null || step.getStepId() == null) {
      throw new IllegalArgumentException("Invalid run step");
    }
    synchronized (runSteps) {
      runSteps.put(step.getStepId(), step);
    }
  }

  public List<AgentStepResult> getSteps(long runId) {
    var runSteps = steps.get(runId);
    if (runSteps == null) {
      return List.of();
    }
    synchronized (runSteps) {
      return List.copyOf(runSteps.values());
    }
  }

  public void remove(long runId) {
    steps.remove(runId);
  }
}
