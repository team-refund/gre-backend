package com.teamrefund.gre.service.orchestrator.execution;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.teamrefund.gre.ai.orchestrator.OrchestratorEngine;
import com.teamrefund.gre.dao.orchestrator.OrchestratorRunDao;
import com.teamrefund.gre.service.orchestrator.event.OrchestratorEventService;
import com.teamrefund.gre.service.orchestrator.run.OrchestratorRunQueuedEvent;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.event.TransactionalEventListenerFactory;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

class OrchestratorDispatchServiceTest {
  private final OrchestratorRunDao runs = mock(OrchestratorRunDao.class);
  private final OrchestratorRunWorker worker = mock(OrchestratorRunWorker.class);
  private final TaskExecutor executor = mock(TaskExecutor.class);
  private final OrchestratorEventService events = mock(OrchestratorEventService.class);

  @SuppressWarnings("unchecked")
  private final ObjectProvider<OrchestratorEngine> engines = mock(ObjectProvider.class);

  private final OrchestratorDispatchService dispatch =
      new OrchestratorDispatchService(runs, worker, executor, engines, events);

  @Test
  void executesOnlyAfterCommitAndDiscardsRolledBackEvents() {
    when(engines.getIfAvailable()).thenReturn(mock(OrchestratorEngine.class));
    dispatch.recover();
    try (var context = new AnnotationConfigApplicationContext()) {
      context.registerBean(TransactionalEventListenerFactory.class);
      context.registerBean(OrchestratorDispatchService.class, () -> dispatch);
      context.refresh();
      var transactions = new TransactionTemplate(new TestTransactionManager());
      transactions.executeWithoutResult(
          status -> {
            context.publishEvent(new OrchestratorRunQueuedEvent(11));
            verifyNoInteractions(executor);
          });
      var task = org.mockito.ArgumentCaptor.forClass(Runnable.class);
      verify(executor).execute(task.capture());
      verifyNoInteractions(worker);
      task.getValue().run();
      verify(worker).execute(11);
      clearInvocations(executor);
      transactions.executeWithoutResult(
          status -> {
            context.publishEvent(new OrchestratorRunQueuedEvent(12));
            status.setRollbackOnly();
          });
      context.publishEvent(new OrchestratorRunQueuedEvent(13));
      verifyNoInteractions(executor);
    }
  }

  @Test
  void recoversInterruptedRunsBeforeDispatchingPendingRuns() {
    when(engines.getIfAvailable()).thenReturn(mock(OrchestratorEngine.class));
    when(runs.findPendingIds(100)).thenReturn(List.of(11L));
    dispatch.dispatchPending();
    verifyNoInteractions(runs, executor);
    dispatch.recover();
    var order = inOrder(runs, executor);
    order.verify(runs).recoverInterrupted();
    order.verify(runs).findPendingIds(100);
    order.verify(executor).execute(any());
  }

  @Test
  void rejectedSubmissionLeavesRunAvailableForReconciliation() {
    when(engines.getIfAvailable()).thenReturn(mock(OrchestratorEngine.class));
    dispatch.recover();
    doThrow(new TaskRejectedException("busy")).doNothing().when(executor).execute(any());
    assertThatCode(() -> dispatch.dispatchCommitted(new OrchestratorRunQueuedEvent(11)))
        .doesNotThrowAnyException();
    when(runs.findPendingIds(100)).thenReturn(List.of(11L));
    dispatch.dispatchPending();
    verify(executor, times(2)).execute(any());
    verifyNoInteractions(worker);
  }

  @Test
  void skipsDuplicateSubmissionsWhileQueuedAndRunning() {
    when(engines.getIfAvailable()).thenReturn(mock(OrchestratorEngine.class));
    dispatch.recover();
    when(runs.findPendingIds(100)).thenReturn(List.of(11L));
    dispatch.dispatchCommitted(new OrchestratorRunQueuedEvent(11));
    dispatch.dispatchPending();
    dispatch.dispatchCommitted(new OrchestratorRunQueuedEvent(11));
    var task = org.mockito.ArgumentCaptor.forClass(Runnable.class);
    verify(executor).execute(task.capture());
    doAnswer(
            call -> {
              dispatch.dispatchPending();
              return null;
            })
        .when(worker)
        .execute(11);
    task.getValue().run();
    verify(executor).execute(any());
    dispatch.dispatchPending();
    verify(executor, times(2)).execute(any());
  }

  @Test
  void releasesSubmissionWhenWorkerFails() {
    when(engines.getIfAvailable()).thenReturn(mock(OrchestratorEngine.class));
    dispatch.recover();
    dispatch.dispatchCommitted(new OrchestratorRunQueuedEvent(11));
    var task = org.mockito.ArgumentCaptor.forClass(Runnable.class);
    verify(executor).execute(task.capture());
    doThrow(new IllegalStateException("database unavailable")).when(worker).execute(11);
    assertThatThrownBy(() -> task.getValue().run()).isInstanceOf(IllegalStateException.class);
    dispatch.dispatchCommitted(new OrchestratorRunQueuedEvent(11));
    verify(executor, times(2)).execute(any());
  }

  private static class TestTransactionManager extends AbstractPlatformTransactionManager {
    @Override
    protected Object doGetTransaction() {
      return new Object();
    }

    @Override
    protected void doBegin(Object transaction, TransactionDefinition definition) {}

    @Override
    protected void doCommit(DefaultTransactionStatus status) {}

    @Override
    protected void doRollback(DefaultTransactionStatus status) {}
  }
}
