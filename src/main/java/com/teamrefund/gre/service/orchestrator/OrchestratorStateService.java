package com.teamrefund.gre.service.orchestrator;

import com.teamrefund.gre.ai.orchestrator.AgentStepResult;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Service;

@Service
public class OrchestratorStateService {
  private final Map<Long, Map<String, AgentStepResult>> steps = new ConcurrentHashMap<>();

  public void start(long runId) {
    steps.put(runId, new LinkedHashMap<>());
  }

  public void update(long runId, AgentStepResult step) {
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
