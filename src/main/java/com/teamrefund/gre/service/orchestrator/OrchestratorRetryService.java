package com.teamrefund.gre.service.orchestrator;

import com.teamrefund.gre.dao.cases.CaseDao;
import com.teamrefund.gre.dao.cases.CaseStatusHistoryDao;
import com.teamrefund.gre.dao.orchestrator.OrchestratorRunDao;
import com.teamrefund.gre.entity.orchestrator.OrchestratorRun;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.exception.ErrorCode;
import com.teamrefund.gre.exception.OrchestratorFailure;
import com.teamrefund.gre.service.auth.ActiveUserService;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 실패한 실행은 보존하고, 복구 가능한 최신 실패에 대해서만 새 실행을 등록합니다. */
@Service
@RequiredArgsConstructor
public class OrchestratorRetryService {
  private final ActiveUserService users;
  private final CaseDao cases;
  private final CaseStatusHistoryDao histories;
  private final OrchestratorRunDao runs;
  private final OrchestratorRunService registration;

  @Transactional
  public OrchestratorRun retry(String loginId, long runId) {
    long userId = users.requireActiveUserId(loginId);
    var failed = runs.findOwnedById(runId, loginId);
    if (failed == null) {
      throw new BusinessException(ErrorCode.ORCHESTRATOR_RUN_NOT_FOUND);
    }
    // 요구사항 수정·완료 저장과 동일하게 사건을 먼저 잠가 동시 재실행을 직렬화합니다.
    var refundCase = cases.lockByIdAndUserId(failed.getCaseId(), userId);
    if (refundCase == null) {
      throw new BusinessException(ErrorCode.CASE_NOT_FOUND);
    }
    var latest = runs.findLatestByCaseId(failed.getCaseId());
    String triggerKey = "retry:" + runId;
    var existing =
        registration.findByTrigger(failed.getCaseId(), failed.getTriggerType(), triggerKey);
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
    var next = registration.enqueue(failed.getCaseId(), failed.getTriggerType(), triggerKey);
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
