package com.teamrefund.gre.service.orchestrator;

import com.teamrefund.gre.dao.orchestrator.OrchestratorRunDao;
import com.teamrefund.gre.entity.orchestrator.OrchestratorRun;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Slf4j
public class OrchestratorRunService {
  private final OrchestratorRunDao orchestratorRunDao;
  private final ApplicationEventPublisher events;

  public OrchestratorRun findByTrigger(long caseId, String triggerType, String triggerKey) {
    return orchestratorRunDao.findByTrigger(caseId, triggerType, triggerKey);
  }

  @Transactional
  public OrchestratorRun enqueue(long caseId, String triggerType, String triggerKey) {
    var run = new OrchestratorRun();
    run.setCaseId(caseId);
    run.setTriggerType(triggerType);
    run.setTriggerKey(triggerKey);
    if (orchestratorRunDao.insertPending(run) != 1 || run.getId() == null) {
      log.debug("Run 등록 생략. caseId={}, triggerType={}", caseId, triggerType);
      return null;
    }
    run.setOrchestratorRunsStatus("PENDING");
    log.info("Run 등록 요청. runId={}, caseId={}, triggerType={}", run.getId(), caseId, triggerType);
    // 사건 변경과 Run 등록이 함께 커밋된 뒤에만 실행을 요청합니다.
    events.publishEvent(new OrchestratorRunQueuedEvent(run.getId()));
    return run;
  }
}
