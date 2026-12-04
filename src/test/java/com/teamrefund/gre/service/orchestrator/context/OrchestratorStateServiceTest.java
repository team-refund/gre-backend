package com.teamrefund.gre.service.orchestrator.context;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import com.teamrefund.gre.ai.orchestrator.AgentStepResult;
import org.junit.jupiter.api.Test;

class OrchestratorStateServiceTest {
  private final OrchestratorStateService states = new OrchestratorStateService();

  @Test
  void replacesStepWithoutChangingItsPositionOrPreviousSnapshot() {
    states.start(11L);
    var started = step("orchestrator", "PROCESSING");
    var review = step("case-review", "COMPLETED");
    var completed = step("orchestrator", "COMPLETED");
    states.update(11L, started);
    states.update(11L, review);
    var previous = states.getSteps(11L);

    states.update(11L, completed);

    assertThat(states.getSteps(11L)).containsExactly(completed, review);
    assertThat(previous).containsExactly(started, review);
  }

  @Test
  void removingRunLeavesOtherRunWithTheSameStepIdIntact() {
    states.start(11L);
    states.start(12L);
    var running = step("orchestrator", "PROCESSING");
    states.update(11L, step("orchestrator", "CANCELLED"));
    states.update(12L, running);

    states.remove(11L);

    assertThat(states.getSteps(11L)).isEmpty();
    assertThat(states.getSteps(12L)).containsExactly(running);
    assertThatIllegalArgumentException().isThrownBy(() -> states.update(11L, running));
  }

  private AgentStepResult step(String stepId, String status) {
    return new AgentStepResult(stepId, null, "Step", status, null, null);
  }
}
