package com.teamrefund.gre.service.cases;

import com.teamrefund.gre.dao.cases.CaseDao;
import com.teamrefund.gre.dao.cases.CaseEvidenceDao;
import com.teamrefund.gre.dao.cases.CaseInteractionDao;
import com.teamrefund.gre.dao.cases.CaseStatusHistoryDao;
import com.teamrefund.gre.dao.email.EmailDraftDao;
import com.teamrefund.gre.dao.orchestrator.OrchestratorRunDao;
import com.teamrefund.gre.dto.query.cases.CaseDetailResult;
import com.teamrefund.gre.dto.query.cases.CasePageResult;
import com.teamrefund.gre.entity.cases.Case;
import com.teamrefund.gre.entity.cases.CaseEvidence;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.exception.ErrorCode;
import com.teamrefund.gre.service.auth.ActiveUserService;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 사건 목록·상세·증빙을 조회합니다. 조회 전에 활성 사용자와 사건 소유권을 확인합니다. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class CaseService {
  private static final int MAX_PAGE_SIZE = 100;
  private static final int MAX_STATUS_LENGTH = 30;

  private final ActiveUserService activeUserService;
  private final CaseDao caseDao;
  private final CaseEvidenceDao caseEvidenceDao;
  private final CaseInteractionDao caseInteractionDao;
  private final CaseStatusHistoryDao caseStatusHistoryDao;
  private final EmailDraftDao emailDraftDao;
  private final OrchestratorRunDao orchestratorRunDao;

  /** 현재 사용자의 사건만 페이지 조회하고 동일한 조건의 전체 건수를 함께 반환합니다. */
  public CasePageResult listCases(String loginId, int page, int size, String status) {
    if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
    var statusFilter = status == null || status.isBlank() ? null : status.strip();
    if (statusFilter != null && statusFilter.length() > MAX_STATUS_LENGTH) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
    var userId = activeUserService.requireActiveUserId(loginId);
    var cases = caseDao.findPageByUserId(userId, statusFilter, size, (long) page * size);
    return new CasePageResult(cases, caseDao.countByUserId(userId, statusFilter));
  }

  /** 상세 화면에 필요한 기본 정보·요구사항·최신 Run·초안 요약·증빙을 구성합니다. */
  public CaseDetailResult getCaseDetail(String loginId, long caseId) {
    var refundCase = requireOwnedCase(loginId, caseId);
    // 이 메서드는 조회만 수행합니다. AI 실행이나 Run 생성은 별도 요청에서 처리합니다.
    return new CaseDetailResult(
        refundCase,
        findRequirement(caseId),
        orchestratorRunDao.findLatestByCaseId(caseId),
        emailDraftDao.findSummariesByCaseId(caseId),
        caseEvidenceDao.findByCaseIdAndUserId(caseId, refundCase.getUserId()));
  }

  /** 본인 사건의 증빙 메타데이터를 조회합니다. 파일 원문 분석은 수행하지 않습니다. */
  public List<CaseEvidence> listEvidences(String loginId, long caseId) {
    var refundCase = requireOwnedCase(loginId, caseId);
    return caseEvidenceDao.findByCaseIdAndUserId(caseId, refundCase.getUserId());
  }

  /** 증빙 ID뿐 아니라 사건 ID도 함께 조회해 다른 사건의 증빙 접근을 방지합니다. */
  public CaseEvidence getEvidence(String loginId, long caseId, long evidenceId) {
    if (evidenceId <= 0) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
    requireOwnedCase(loginId, caseId);
    var evidence = caseEvidenceDao.findByCaseIdAndEvidenceId(caseId, evidenceId);
    if (evidence == null) {
      throw new BusinessException(ErrorCode.CASE_EVIDENCE_NOT_FOUND);
    }
    return evidence;
  }

  /** 인증 사용자 ID는 서버에서 구하고, 그 사용자가 소유한 사건만 반환합니다. */
  private Case requireOwnedCase(String loginId, long caseId) {
    if (caseId <= 0) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
    var userId = activeUserService.requireActiveUserId(loginId);
    var refundCase = caseDao.findByIdAndUserId(caseId, userId);
    if (refundCase == null) {
      throw new BusinessException(ErrorCode.CASE_NOT_FOUND);
    }
    return refundCase;
  }

  /** 수정한 요구사항이 있으면 최신 값을, 없으면 사건 등록 당시 입력을 사용합니다. */
  private String findRequirement(long caseId) {
    var requirement =
        caseInteractionDao.findLatestRequirement(caseId, CaseRequirementService.TRIGGER_KEY_PREFIX);
    return requirement == null ? caseStatusHistoryDao.findRegistrationPrompt(caseId) : requirement;
  }
}
