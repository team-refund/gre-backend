package com.teamrefund.gre.service.orchestrator;

import com.teamrefund.gre.ai.orchestrator.CaseContext;
import com.teamrefund.gre.dao.cases.CaseDao;
import com.teamrefund.gre.dao.cases.CaseEvidenceDao;
import com.teamrefund.gre.dao.cases.CaseInteractionDao;
import com.teamrefund.gre.dao.cases.CaseStatusHistoryDao;
import com.teamrefund.gre.dao.gmail.GmailMessageDao;
import com.teamrefund.gre.dao.user.UserDao;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class OrchestratorContextService {
  private final CaseDao cases;
  private final CaseEvidenceDao evidences;
  private final CaseInteractionDao interactions;
  private final CaseStatusHistoryDao histories;
  private final GmailMessageDao messages;
  private final UserDao users;

  @Transactional(readOnly = true)
  public CaseContext load(long caseId) {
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
    var answeredFacts =
        interactions.findPage(caseId, "ANSWERED", 100, 0).stream()
            .filter(item -> item.getResponse() != null)
            .map(
                item ->
                    new CaseContext.VerifiedFact(
                        "userResponse",
                        item.getResponse(),
                        "CASE_INTERACTION",
                        Long.toString(item.getId()),
                        false))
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
        answeredFacts,
        evidenceIds,
        messageIds);
  }
}
