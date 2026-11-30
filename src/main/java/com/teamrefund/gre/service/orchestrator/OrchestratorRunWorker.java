package com.teamrefund.gre.service.orchestrator;

import com.teamrefund.gre.ai.orchestrator.OrchestratorEngine;
import com.teamrefund.gre.ai.orchestrator.OrchestratorState;
import com.teamrefund.gre.dao.orchestrator.OrchestratorRunDao;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

@Service
@RequiredArgsConstructor
@Slf4j
public class OrchestratorRunWorker {
  private final OrchestratorRunDao runs;
  private final ObjectProvider<OrchestratorEngine> engines;
  private final OrchestratorEventService events;
  private final OrchestratorContextService contexts;
  private final OrchestratorCompletionService completion;
  private final OrchestratorStateService states;
  private final OrchestratorValidationService validation;
  private final JsonMapper jsonMapper;

  public void execute(long runId) {
    if (runs.claimPending(runId) != 1) {
      return;
    }
    states.start(runId);
    events.publish(runId);
    try {
      var run = runs.findById(runId);
      var engine = engines.getIfAvailable();
      if (engine == null) {
        runs.markFailed(runId, "ORCHESTRATOR_ENGINE_UNAVAILABLE");
        return;
      }
      var prompt =
          new ClassPathResource("prompts/orchestrator/system.st")
              .getContentAsString(StandardCharsets.UTF_8);
      var state =
          new OrchestratorState(
              runId, run.getTriggerType(), contexts.load(run.getCaseId()), List.of());
      validation.validateState(state);
      var result =
          engine.execute(
              state,
              prompt,
              step -> {
                states.update(runId, step);
                var snapshot = Map.of("steps", states.getSteps(runId));
                runs.updateProgress(runId, jsonMapper.writeValueAsString(snapshot));
                events.publish(runId);
              });
      if (result == null || result.getResultData() == null) {
        throw new IllegalStateException("Missing execution result");
      }
      completion.complete(runId, result, states.getSteps(runId));
    } catch (Exception exception) {
      log.error("Orchestrator run {} failed", runId, exception);
      runs.markFailed(runId, "ORCHESTRATOR_EXECUTION_FAILED");
    } finally {
      states.remove(runId);
      events.publish(runId);
    }
  }
}
