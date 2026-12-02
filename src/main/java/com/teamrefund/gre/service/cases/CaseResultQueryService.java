package com.teamrefund.gre.service.cases;

import com.teamrefund.gre.ai.policy.PolicyReviewResult;
import com.teamrefund.gre.dao.cases.CaseDao;
import com.teamrefund.gre.dao.cases.CaseStatusHistoryDao;
import com.teamrefund.gre.dao.orchestrator.OrchestratorRunDao;
import com.teamrefund.gre.dto.query.cases.CaseHistoryPageResult;
import com.teamrefund.gre.dto.query.cases.CasePolicyReviewResult;
import com.teamrefund.gre.entity.cases.Case;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.exception.ErrorCode;
import com.teamrefund.gre.service.auth.ActiveUserService;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** 사건 상태 이력과 Run에 저장된 정책 스냅샷을 소유권 확인 후 조회합니다. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class CaseResultQueryService {
  private static final int MAX_PAGE_SIZE = 100;
  private final ActiveUserService users;
  private final CaseDao cases;
  private final CaseStatusHistoryDao histories;
  private final OrchestratorRunDao runs;
  private final JsonMapper jsonMapper;

  public CaseHistoryPageResult listHistories(String loginId, long caseId, int page, int size) {
    if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
    var refundCase = requireOwnedCase(loginId, caseId);
    return new CaseHistoryPageResult(
        histories.findPageByCaseIdAndUserId(
            caseId, refundCase.getUserId(), size, (long) page * size),
        histories.countByCaseIdAndUserId(caseId, refundCase.getUserId()));
  }

  public CasePolicyReviewResult getPolicyReview(String loginId, long caseId, Long runId) {
    requireOwnedCase(loginId, caseId);
    if (runId != null && runId <= 0) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
    var run = runId == null ? runs.findLatestByCaseId(caseId) : runs.findOwnedById(runId, loginId);
    if (runId != null && (run == null || !Objects.equals(run.getCaseId(), caseId))) {
      throw new BusinessException(ErrorCode.ORCHESTRATOR_RUN_NOT_FOUND);
    }
    // 실행 중이거나 취소·실패한 Run을 과거 성공 결과로 대체하지 않습니다.
    if (run == null
        || !"COMPLETED".equals(run.getOrchestratorRunsStatus())
        || run.getResultData() == null) {
      return new CasePolicyReviewResult(run, null);
    }
    // 완료된 Run에 저장된 정책 결과만 조회합니다.
    var snapshot =
        jsonMapper.readValue(run.getResultData(), new TypeReference<Map<String, Object>>() {});
    if (snapshot == null
        || !(snapshot.get("result") instanceof Map<?, ?> result)
        || !(result.get("policyReviewResult") instanceof Map<?, ?> policyReview)) {
      return new CasePolicyReviewResult(run, null);
    }
    var review = jsonMapper.convertValue(policyReview, PolicyReviewResult.class);
    if (!Objects.equals(review.getCaseId(), caseId)) {
      throw new IllegalStateException("Stored policy review belongs to another case");
    }
    return new CasePolicyReviewResult(run, review);
  }

  private Case requireOwnedCase(String loginId, long caseId) {
    if (caseId <= 0) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
    var userId = users.requireActiveUserId(loginId);
    var refundCase = cases.findByIdAndUserId(caseId, userId);
    if (refundCase == null) {
      throw new BusinessException(ErrorCode.CASE_NOT_FOUND);
    }
    return refundCase;
  }
}
