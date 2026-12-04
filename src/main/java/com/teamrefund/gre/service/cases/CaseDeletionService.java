package com.teamrefund.gre.service.cases;

import com.teamrefund.gre.dao.cases.CaseDao;
import com.teamrefund.gre.dao.cases.CaseEvidenceDao;
import com.teamrefund.gre.dao.cases.CaseInteractionDao;
import com.teamrefund.gre.dao.cases.CaseStatusHistoryDao;
import com.teamrefund.gre.dao.email.EmailDraftAttachmentDao;
import com.teamrefund.gre.dao.email.EmailDraftDao;
import com.teamrefund.gre.dao.email.EmailDraftMessageDao;
import com.teamrefund.gre.dao.email.EmailSendAttemptDao;
import com.teamrefund.gre.dao.gmail.GmailMessageDao;
import com.teamrefund.gre.dao.gmail.GmailThreadLinkDao;
import com.teamrefund.gre.dao.orchestrator.OrchestratorRunDao;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.exception.ErrorCode;
import com.teamrefund.gre.service.auth.ActiveUserService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class CaseDeletionService {
  private final ActiveUserService users;
  private final CaseDao cases;
  private final OrchestratorRunDao runs;
  private final EmailSendAttemptDao sendAttempts;
  private final EmailDraftMessageDao draftMessages;
  private final EmailDraftAttachmentDao draftAttachments;
  private final GmailMessageDao emailMessages;
  private final GmailThreadLinkDao emailThreads;
  private final CaseInteractionDao interactions;
  private final CaseStatusHistoryDao histories;
  private final CaseEvidenceDao evidences;
  private final EmailDraftDao drafts;

  @Transactional
  public void deleteCase(String loginId, long caseId) {
    long userId = users.requireActiveUserId(loginId);
    if (cases.lockByIdAndUserId(caseId, userId) == null) {
      throw new BusinessException(ErrorCode.CASE_NOT_FOUND);
    }
    if (runs.lockAndCheckActiveRuns(caseId) || sendAttempts.hasUnsettledSendAttempt(caseId)) {
      throw new BusinessException(ErrorCode.CASE_LIFECYCLE_CONFLICT);
    }

    draftMessages.deleteEmbeddingsByCaseId(caseId);
    draftAttachments.deleteByCaseId(caseId);
    draftMessages.deleteByCaseId(caseId);
    sendAttempts.deleteByCaseId(caseId);
    emailMessages.deleteByCaseId(caseId);
    emailThreads.deleteByCaseId(caseId);
    interactions.deleteByCaseId(caseId);
    runs.deleteByCaseId(caseId);
    histories.deleteByCaseId(caseId);
    evidences.deleteByCaseId(caseId);
    drafts.deleteByCaseId(caseId);
    if (cases.deleteByIdAndUserId(caseId, userId) != 1) {
      throw new BusinessException(ErrorCode.CASE_NOT_FOUND);
    }
  }
}
