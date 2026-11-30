package com.teamrefund.gre.service.orchestrator;

import com.teamrefund.gre.ai.orchestrator.OrchestratorEngine;
import com.teamrefund.gre.dao.orchestrator.OrchestratorRunDao;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Service;

@ConditionalOnProperty(
    name = "gre.orchestrator.enabled",
    havingValue = "true",
    matchIfMissing = true)
/** 단일 서버에서 대기 Run을 큐에 등록합니다. DB 선점은 Worker가 수행합니다. */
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
    // 서버가 중단됐을 때 실행 중이던 Run은 PENDING으로 되돌려 처음부터 재실행합니다.
    if (engines.getIfAvailable() == null) {
      return;
    }
    runs.recoverInterrupted();
    ready.set(true);
    dispatchPending();
  }

  @Scheduled(fixedDelay = 3000)
  public void dispatchPending() {
    // 큐에 이미 등록된 Run은 건너뜁니다. 큐가 가득 차면 다음 주기에 다시 시도합니다.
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
