package com.teamrefund.gre.service.orchestrator;

import com.teamrefund.gre.ai.orchestrator.OrchestratorEngine;
import com.teamrefund.gre.dao.orchestrator.OrchestratorRunDao;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
@Slf4j
public class OrchestratorDispatchService {
  private final OrchestratorRunDao runs;
  private final OrchestratorRunWorker worker;
  private final ThreadPoolTaskExecutor orchestratorExecutor;
  private final ObjectProvider<OrchestratorEngine> engines;
  private final Set<Long> queued = ConcurrentHashMap.newKeySet();
  private final AtomicBoolean ready = new AtomicBoolean();

  @EventListener(ApplicationReadyEvent.class)
  public void recover() {
    if (engines.getIfAvailable() == null) {
      return;
    }
    runs.recoverInterrupted();
    ready.set(true);
    dispatchPending();
  }

  @Scheduled(fixedDelay = 3000)
  public void dispatchPending() {
    if (!ready.get() || engines.getIfAvailable() == null) {
      return;
    }
    try {
      for (long runId : runs.findPendingIds(100)) {
        if (!queued.add(runId)) {
          continue;
        }
        try {
          orchestratorExecutor.execute(
              () -> {
                try {
                  worker.execute(runId);
                } finally {
                  queued.remove(runId);
                }
              });
        } catch (TaskRejectedException exception) {
          queued.remove(runId);
          break;
        }
      }
    } catch (Exception exception) {
      log.error("Could not dispatch pending orchestrator runs", exception);
    }
  }
}
