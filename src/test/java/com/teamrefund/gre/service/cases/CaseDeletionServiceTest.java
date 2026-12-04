package com.teamrefund.gre.service.cases;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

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
import com.teamrefund.gre.entity.cases.Case;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.exception.ErrorCode;
import com.teamrefund.gre.service.auth.ActiveUserService;
import org.junit.jupiter.api.Test;

class CaseDeletionServiceTest {
  private final ActiveUserService users = mock(ActiveUserService.class);
  private final CaseDao cases = mock(CaseDao.class);
  private final OrchestratorRunDao runs = mock(OrchestratorRunDao.class);
  private final EmailSendAttemptDao sendAttempts = mock(EmailSendAttemptDao.class);
  private final EmailDraftMessageDao draftMessages = mock(EmailDraftMessageDao.class);
  private final EmailDraftAttachmentDao draftAttachments = mock(EmailDraftAttachmentDao.class);
  private final GmailMessageDao emailMessages = mock(GmailMessageDao.class);
  private final GmailThreadLinkDao emailThreads = mock(GmailThreadLinkDao.class);
  private final CaseInteractionDao interactions = mock(CaseInteractionDao.class);
  private final CaseStatusHistoryDao histories = mock(CaseStatusHistoryDao.class);
  private final CaseEvidenceDao evidences = mock(CaseEvidenceDao.class);
  private final EmailDraftDao drafts = mock(EmailDraftDao.class);
  private final CaseDeletionService service =
      new CaseDeletionService(
          users,
          cases,
          runs,
          sendAttempts,
          draftMessages,
          draftAttachments,
          emailMessages,
          emailThreads,
          interactions,
          histories,
          evidences,
          drafts);

  @Test
  void doesNotDeleteAnotherUsersCase() {
    when(users.requireActiveUserId("test1")).thenReturn(5L);

    assertThatThrownBy(() -> service.deleteCase("test1", 14L))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.CASE_NOT_FOUND));
    verifyNoInteractions(
        runs,
        sendAttempts,
        draftMessages,
        draftAttachments,
        emailMessages,
        emailThreads,
        interactions,
        histories,
        evidences,
        drafts);
  }

  @Test
  void rejectsDeletionWhileAnEmailSendIsUnsettled() {
    when(users.requireActiveUserId("test1")).thenReturn(5L);
    when(cases.lockByIdAndUserId(14L, 5L)).thenReturn(new Case());
    when(sendAttempts.hasUnsettledSendAttempt(14L)).thenReturn(true);

    assertThatThrownBy(() -> service.deleteCase("test1", 14L))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.CASE_LIFECYCLE_CONFLICT));
    verify(cases, never()).deleteByIdAndUserId(14L, 5L);
  }
}
