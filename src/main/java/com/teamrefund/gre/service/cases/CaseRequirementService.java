package com.teamrefund.gre.service.cases;

import com.teamrefund.gre.dao.cases.CaseDao;
import com.teamrefund.gre.dao.cases.CaseInteractionDao;
import com.teamrefund.gre.dao.cases.CaseStatusHistoryDao;
import com.teamrefund.gre.entity.orchestrator.OrchestratorRun;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.exception.ErrorCode;
import com.teamrefund.gre.service.auth.ActiveUserService;
import com.teamrefund.gre.service.orchestrator.run.OrchestratorRunService;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 요구사항 수정과 답변 이력·새 Run·사건 상태를 한 트랜잭션으로 저장합니다. */
@Service
@RequiredArgsConstructor
public class CaseRequirementService {
  static final String TRIGGER_KEY_PREFIX = "requirement:";

  private static final String USER_INFO_UPDATED = "USER_INFO_UPDATED";
  private static final String ANALYZING = "ANALYZING";

  private final ActiveUserService activeUserService;
  private final CaseDao caseDao;
  private final CaseInteractionDao caseInteractionDao;
  private final CaseStatusHistoryDao caseStatusHistoryDao;
  private final OrchestratorRunService orchestratorRunService;

  @Transactional
  public OrchestratorRun submitRequirementUpdate(
      String loginId, long caseId, UUID requestKey, String requirement) {
    if (caseId <= 0) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
    var userId = activeUserService.requireActiveUserId(loginId);
    // 같은 사건의 동시 수정을 직렬화해 중복 Run이나 상태 이력이 생성되지 않게 합니다.
    var refundCase = caseDao.lockByIdAndUserId(caseId, userId);
    if (refundCase == null) {
      throw new BusinessException(ErrorCode.CASE_NOT_FOUND);
    }

    var text = requirement.strip();
    var triggerKey = TRIGGER_KEY_PREFIX + requestKey;
    // 동일 요청 키와 동일 내용의 재전송은 기존 Run을 반환하고, 내용이 다르면 충돌로 처리합니다.
    var existingRun = orchestratorRunService.findByTrigger(caseId, USER_INFO_UPDATED, triggerKey);
    if (existingRun != null) {
      if (!text.equals(
          caseInteractionDao.findRequirementByRunId(
              caseId, existingRun.getId(), TRIGGER_KEY_PREFIX))) {
        throw new BusinessException(ErrorCode.CASE_REQUIREMENT_CONFLICT);
      }
      return existingRun;
    }

    var currentStatus = refundCase.getCasesStatus();
    if ("CLOSED".equals(currentStatus) || "RESOLVED".equals(currentStatus)) {
      throw new BusinessException(ErrorCode.CASE_REQUIREMENT_CONFLICT);
    }

    // 이전 Run을 재개하지 않고 수정된 요구사항을 분석할 새로운 Run을 등록합니다.
    var run = orchestratorRunService.enqueue(caseId, USER_INFO_UPDATED, triggerKey);
    if (run == null) {
      throw new BusinessException(ErrorCode.CASE_REQUIREMENT_CONFLICT);
    }
    if (caseInteractionDao.insertRequirementUpdate(caseId, run.getId(), "사용자 요구사항 수정", text) != 1) {
      throw new BusinessException(ErrorCode.CASE_REQUIREMENT_CONFLICT);
    }
    if (!ANALYZING.equals(currentStatus)) {
      if (caseDao.updateStatus(caseId, userId, ANALYZING) != 1) {
        throw new BusinessException(ErrorCode.CASE_REQUIREMENT_CONFLICT);
      }
      caseStatusHistoryDao.insertHistory(caseId, ANALYZING, "사용자 요구사항 수정으로 분석을 요청했습니다.");
    }
    return run;
  }
}
