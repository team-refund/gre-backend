package com.teamrefund.gre.service.orchestrator;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.teamrefund.gre.dao.orchestrator.OrchestratorRunDao;
import com.teamrefund.gre.entity.orchestrator.OrchestratorRun;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

class OrchestratorRunServiceTest {
  private final OrchestratorRunDao runs = mock(OrchestratorRunDao.class);
  private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
  private final OrchestratorRunService service = new OrchestratorRunService(runs, events);

  @Test
  void publishesExecutionRequestForNewRun() {
    when(runs.insertPending(any()))
        .thenAnswer(
            call -> {
              OrchestratorRun run = call.getArgument(0);
              run.setId(11L);
              return 1;
            });
    var run = service.enqueue(7, "CASE_CREATED", "7");
    assertThat(run.getOrchestratorRunsStatus()).isEqualTo("PENDING");
    verify(events).publishEvent(new OrchestratorRunQueuedEvent(11));
  }

  @Test
  void duplicateTriggerDoesNotPublishExecutionRequest() {
    when(runs.insertPending(any())).thenReturn(0);
    assertThat(service.enqueue(7, "CASE_CREATED", "7")).isNull();
    verifyNoInteractions(events);
  }
}
