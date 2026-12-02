package com.teamrefund.gre.service.orchestrator.execution;

import com.teamrefund.gre.ai.orchestrator.OrchestratorEngine;
import com.teamrefund.gre.dao.orchestrator.OrchestratorRunDao;
import com.teamrefund.gre.service.orchestrator.event.OrchestratorEventService;
import com.teamrefund.gre.service.orchestrator.run.OrchestratorRunQueuedEvent;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionalEventListener;

/** 단일 서버에서 커밋된 Run을 기본 실행기에 전달하고 누락된 실행 요청을 복구합니다. */
@ConditionalOnProperty(
    name = "gre.orchestrator.enabled",
    havingValue = "true",
    matchIfMissing = true)
@Service
@Slf4j
public class OrchestratorDispatchService {
  private final OrchestratorRunDao runs;
  private final OrchestratorRunWorker worker;
  private final TaskExecutor executor;
  private final ObjectProvider<OrchestratorEngine> engines;
  private final OrchestratorEventService events;
  private final AtomicBoolean ready = new AtomicBoolean();
  // 실행기의 대기 작업까지 포함합니다. 영속 상태와 실제 실행 선점은 DB가 담당합니다.
  private final Set<Long> submittedRunIds = ConcurrentHashMap.newKeySet();

  public OrchestratorDispatchService(
      OrchestratorRunDao runs,
      OrchestratorRunWorker worker,
      @Qualifier("applicationTaskExecutor") TaskExecutor executor,
      ObjectProvider<OrchestratorEngine> engines,
      OrchestratorEventService events) {
    this.runs = runs;
    this.worker = worker;
    this.executor = executor;
    this.engines = engines;
    this.events = events;
  }

  @TransactionalEventListener
  public void dispatchCommitted(OrchestratorRunQueuedEvent event) {
    // 취소 상태가 커밋된 뒤 이전 Run 구독을 종료합니다.
    event.getCancelledRunIds().forEach(events::publish);
    if (ready.get()) {
      dispatch(event.getRunId());
    }
  }

  @EventListener(ApplicationReadyEvent.class)
  public void recover() {
    if (engines.getIfAvailable() == null) {
      return;
    }
    // 중단된 실행은 처음부터 재실행합니다. FAILED는 자동 재시도하지 않습니다.
    runs.recoverInterrupted();
    ready.set(true);
    dispatchPending();
  }

  @Scheduled(fixedDelay = 3000)
  public void dispatchPending() {
    if (!ready.get()) {
      return;
    }
    try {
      // 커밋 직후 서버가 중단되거나 실행 요청이 거절되어도 DB의 PENDING으로 복구합니다.
      for (long runId : runs.findPendingIds(100)) {
        if (!dispatch(runId)) {
          break;
        }
      }
    } catch (Exception exception) {
      log.error("Could not dispatch pending orchestrator runs", exception);
    }
  }

  private boolean dispatch(long runId) {
    if (!submittedRunIds.add(runId)) {
      log.debug("Run 중복 제출 생략. runId={}", runId);
      return true;
    }
    try {
      executor.execute(
          () -> {
            try {
              // DB 선점을 통과한 Run만 내부 단계를 순차 실행합니다.
              worker.execute(runId);
            } finally {
              submittedRunIds.remove(runId);
            }
          });
      log.info("Run 실행기 제출 완료. runId={}", runId);
      return true;
    } catch (TaskRejectedException exception) {
      submittedRunIds.remove(runId);
      log.warn("Orchestrator execution deferred: runId={}", runId);
      return false;
    }
  }
}
