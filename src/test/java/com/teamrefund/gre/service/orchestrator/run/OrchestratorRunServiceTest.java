package com.teamrefund.gre.service.orchestrator.run;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.teamrefund.gre.dao.cases.CaseDao;
import com.teamrefund.gre.dao.cases.CaseInteractionDao;
import com.teamrefund.gre.dao.cases.CaseStatusHistoryDao;
import com.teamrefund.gre.dao.email.EmailSendAttemptDao;
import com.teamrefund.gre.dao.orchestrator.OrchestratorRunDao;
import com.teamrefund.gre.entity.orchestrator.OrchestratorRun;
import com.teamrefund.gre.exception.OrchestratorRunCancelledException;
import com.teamrefund.gre.service.auth.ActiveUserService;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

class OrchestratorRunServiceTest {
  private final OrchestratorRunDao runs = mock(OrchestratorRunDao.class);
  private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
  private final CaseInteractionDao interactions = mock(CaseInteractionDao.class);
  private final OrchestratorRunService service =
      new OrchestratorRunService(
          runs,
          events,
          interactions,
          mock(ActiveUserService.class),
          mock(CaseDao.class),
          mock(CaseStatusHistoryDao.class),
          mock(EmailSendAttemptDao.class));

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
    verify(runs, never()).cancelOtherActiveRuns(anyLong(), anyLong());
    verifyNoInteractions(interactions);
  }

  @Test
  void newRunCancelsPreviousActiveRunsAndPublishesTheirIdsAfterRegistration() {
    when(runs.insertPending(any()))
        .thenAnswer(
            call -> {
              ((OrchestratorRun) call.getArgument(0)).setId(12L);
              return 1;
            });
    when(runs.cancelOtherActiveRuns(7, 12)).thenReturn(List.of(10L, 11L));
    service.enqueue(7, "USER_INFO_UPDATED", "new-request");
    var order = inOrder(runs, interactions, events);
    order.verify(runs).insertPending(any());
    order.verify(runs).cancelOtherActiveRuns(7, 12);
    order.verify(interactions).cancelPendingByCaseId(7);
    order.verify(events).publishEvent(new OrchestratorRunQueuedEvent(12, List.of(10L, 11L)));
  }

  @Test
  void cancellationCheckDoesNotTreatCancelledRunAsFailure() {
    var run = new OrchestratorRun();
    run.setOrchestratorRunsStatus("CANCELLED");
    when(runs.findById(11)).thenReturn(run);
    assertThatThrownBy(() -> service.throwIfCancelled(11))
        .isInstanceOf(OrchestratorRunCancelledException.class);
  }
}
