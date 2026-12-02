package com.teamrefund.gre.service.orchestrator.run;

import com.teamrefund.gre.dao.cases.CaseDao;
import com.teamrefund.gre.dao.cases.CaseInteractionDao;
import com.teamrefund.gre.dao.cases.CaseStatusHistoryDao;
import com.teamrefund.gre.dao.orchestrator.OrchestratorRunDao;
import com.teamrefund.gre.entity.orchestrator.OrchestratorRun;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.exception.ErrorCode;
import com.teamrefund.gre.exception.OrchestratorFailure;
import com.teamrefund.gre.exception.OrchestratorRunCancelledException;
import com.teamrefund.gre.service.auth.ActiveUserService;
import java.util.Set;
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
  private final CaseInteractionDao interactions;
  private final ActiveUserService users;
  private final CaseDao cases;
  private final CaseStatusHistoryDao histories;

  public OrchestratorRun findByTrigger(long caseId, String triggerType, String triggerKey) {
    return orchestratorRunDao.findByTrigger(caseId, triggerType, triggerKey);
  }

  @Transactional
  public OrchestratorRun enqueue(long caseId, String triggerType, String triggerKey) {
    return registerPendingRun(caseId, triggerType, triggerKey);
  }

  private OrchestratorRun registerPendingRun(long caseId, String triggerType, String triggerKey) {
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
    // 호출 서비스가 보유한 사건 잠금 안에서 이전 실행 취소와 새 실행 등록을 함께 커밋합니다.
    var cancelledRunIds = orchestratorRunDao.cancelOtherActiveRuns(caseId, run.getId());
    interactions.cancelPendingByCaseId(caseId);
    events.publishEvent(new OrchestratorRunQueuedEvent(run.getId(), cancelledRunIds));
    return run;
  }

  @Transactional(readOnly = true)
  public void throwIfCancelled(long runId) {
    var run = orchestratorRunDao.findById(runId);
    if (run == null) {
      throw new IllegalStateException("Run does not exist: " + runId);
    }
    if ("CANCELLED".equals(run.getOrchestratorRunsStatus())) {
      throw new OrchestratorRunCancelledException(runId);
    }
  }

  @Transactional
  public OrchestratorRun retry(String loginId, long runId) {
    long userId = users.requireActiveUserId(loginId);
    var failed = orchestratorRunDao.findOwnedById(runId, loginId);
    if (failed == null) {
      throw new BusinessException(ErrorCode.ORCHESTRATOR_RUN_NOT_FOUND);
    }
    // 요구사항 수정·완료 저장과 동일하게 사건을 먼저 잠가 동시 재실행을 직렬화합니다.
    var refundCase = cases.lockByIdAndUserId(failed.getCaseId(), userId);
    if (refundCase == null) {
      throw new BusinessException(ErrorCode.CASE_NOT_FOUND);
    }
    var latest = orchestratorRunDao.findLatestByCaseId(failed.getCaseId());
    String triggerKey = "retry:" + runId;
    var existing = findByTrigger(failed.getCaseId(), failed.getTriggerType(), triggerKey);
    // 같은 실패에 대한 중복 요청은 새 Run을 추가하지 않습니다. 이후 다른 실행이 있으면 충돌입니다.
    if (existing != null && latest.getId().equals(existing.getId())) {
      return existing;
    }
    if (!latest.getId().equals(failed.getId())
        || !"FAILED".equals(failed.getOrchestratorRunsStatus())
        || !OrchestratorFailure.isRetryable(failed.getErrorMessage())
        || Set.of("CLOSED", "RESOLVED").contains(refundCase.getCasesStatus())) {
      throw new BusinessException(ErrorCode.ORCHESTRATOR_RETRY_CONFLICT);
    }
    var next = registerPendingRun(failed.getCaseId(), failed.getTriggerType(), triggerKey);
    if (next == null) {
      throw new BusinessException(ErrorCode.ORCHESTRATOR_RETRY_CONFLICT);
    }
    if (!"ANALYZING".equals(refundCase.getCasesStatus())) {
      if (cases.updateStatus(failed.getCaseId(), userId, "ANALYZING") != 1) {
        throw new BusinessException(ErrorCode.ORCHESTRATOR_RETRY_CONFLICT);
      }
      histories.insertHistory(failed.getCaseId(), "ANALYZING", "실패한 분석의 재실행을 요청했습니다.");
    }
    return next;
  }
}
