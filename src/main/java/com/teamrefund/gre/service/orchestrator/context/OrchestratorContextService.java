package com.teamrefund.gre.service.orchestrator.context;

import com.teamrefund.gre.ai.orchestrator.CaseContext;
import com.teamrefund.gre.ai.orchestrator.OrchestratorState;
import com.teamrefund.gre.dao.cases.CaseDao;
import com.teamrefund.gre.dao.cases.CaseEvidenceDao;
import com.teamrefund.gre.dao.cases.CaseInteractionDao;
import com.teamrefund.gre.dao.cases.CaseStatusHistoryDao;
import com.teamrefund.gre.dao.gmail.GmailMessageDao;
import com.teamrefund.gre.dao.orchestrator.OrchestratorRunDao;
import com.teamrefund.gre.dao.user.UserDao;
import com.teamrefund.gre.dto.query.gmail.CaseEmailMessageResult;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

/** 지휘자에게 전달할 사건의 기본 정보와 출처 ID를 DB에서 조회합니다. */
@Service
@RequiredArgsConstructor
public class OrchestratorContextService {
  private final CaseDao cases;
  private final CaseEvidenceDao evidences;
  private final CaseInteractionDao interactions;
  private final CaseStatusHistoryDao histories;
  private final GmailMessageDao messages;
  private final UserDao users;
  private final OrchestratorRunDao runs;

  @Transactional(readOnly = true)
  public CaseContext load(long caseId) {
    // 메일·증빙의 상세 분석은 도구가 수행합니다. 여기서는 사건과 자료 참조를 구성합니다.
    var refundCase = cases.findById(caseId);
    if (refundCase == null) {
      throw new IllegalStateException("Run case does not exist");
    }
    var user = users.findById(refundCase.getUserId());
    if (user == null || !"ACTIVE".equals(user.getUsersStatus())) {
      throw new IllegalStateException("Run owner is not active");
    }
    var requirement = interactions.findLatestRequirement(caseId, "requirement:");
    if (requirement == null) {
      requirement = histories.findRegistrationPrompt(caseId);
    }
    var evidenceIds =
        evidences.findByCaseIdAndUserId(caseId, user.getId()).stream()
            .map(item -> item.getId())
            .toList();
    var messageIds =
        messages.findPageByCaseId(caseId, 0, 100).stream()
            .map(item -> item.getMessageId())
            .toList();
    return new CaseContext(
        refundCase.getId(),
        refundCase.getCasesStatus(),
        refundCase.getCaseType(),
        refundCase.getMerchantName(),
        refundCase.getPurchaseSite(),
        refundCase.getOrderNumber(),
        refundCase.getPurchaseDate(),
        refundCase.getPaymentAmount(),
        requirement,
        loadAnsweredFacts(caseId),
        evidenceIds,
        messageIds);
  }

  @Transactional(readOnly = true)
  public List<CaseContext.VerifiedFact> loadAnsweredFacts(long caseId) {
    return interactions.findAnsweredByCaseId(caseId, 100).stream()
        .filter(item -> item.getResponse() != null && item.getPrompt() != null)
        .map(
            item ->
                new CaseContext.VerifiedFact(
                    "userResponse",
                    item.getPrompt() + "\n" + item.getResponse(),
                    "CASE_INTERACTION",
                    Long.toString(item.getId()),
                    false))
        .toList();
  }

  @Transactional(readOnly = true)
  public List<Long> findPhotosNeedingAnalysis(OrchestratorState state) {
    var context = state.getCaseContext();
    var evidenceIds = context.getEvidenceIds();
    if (evidenceIds == null || evidenceIds.isEmpty()) {
      return List.of();
    }
    var refundCase = cases.findById(context.getCaseId());
    return evidences.findByCaseIdAndUserId(context.getCaseId(), refundCase.getUserId()).stream()
        .filter(item -> evidenceIds.contains(item.getId()))
        .filter(item -> "IMAGE".equals(item.getEvidenceType()))
        .filter(item -> !StringUtils.hasText(item.getDescription()))
        .map(item -> item.getId())
        .toList();
  }

  @Transactional(readOnly = true)
  public boolean isAwaitingSellerReply(long caseId) {
    return messages.isAwaitingSellerReply(caseId);
  }

  @Transactional(readOnly = true)
  public CaseEmailMessageResult findLatestOutbound(long caseId) {
    return messages.findLatestOutbound(caseId);
  }

  @Transactional(readOnly = true)
  public String requireMerchantEmail(long caseId) {
    var refundCase = cases.findById(caseId);
    if (refundCase == null || !StringUtils.hasText(refundCase.getMerchantEmail())) {
      throw new IllegalStateException("Run case has no merchant email");
    }
    return refundCase.getMerchantEmail();
  }

  @Transactional(readOnly = true)
  public String requireLoginId(OrchestratorState state) {
    var run = runs.findById(state.getRunId());
    if (run == null || !Objects.equals(run.getCaseId(), state.getCaseContext().getCaseId())) {
      throw new IllegalStateException("Run and case do not match");
    }
    var refundCase = cases.findById(run.getCaseId());
    var user = refundCase == null ? null : users.findById(refundCase.getUserId());
    if (user == null || !"ACTIVE".equals(user.getUsersStatus()) || user.getDeletedAt() != null) {
      throw new IllegalStateException("Run owner is not active");
    }
    return user.getLoginId();
  }
}
