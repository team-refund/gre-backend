package com.teamrefund.gre.service.email;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.teamrefund.gre.dao.cases.CaseDao;
import com.teamrefund.gre.dao.cases.CaseStatusHistoryDao;
import com.teamrefund.gre.dao.email.EmailDraftDao;
import com.teamrefund.gre.dao.email.EmailSendAttemptDao;
import com.teamrefund.gre.dao.gmail.CaseEmailDao;
import com.teamrefund.gre.dto.query.email.EmailDraftRow;
import com.teamrefund.gre.dto.query.email.EmailDraftSummary;
import com.teamrefund.gre.dto.query.email.EmailSendAttempt;
import com.teamrefund.gre.dto.query.gmail.GmailReplyTarget;
import com.teamrefund.gre.dto.request.email.EmailDraftContentRequest;
import com.teamrefund.gre.entity.cases.Case;
import com.teamrefund.gre.entity.email.EmailDraftStatus;
import com.teamrefund.gre.entity.email.EmailSendStatus;
import com.teamrefund.gre.entity.gmail.GmailConnection;
import com.teamrefund.gre.entity.gmail.GmailConnectionStatus;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.exception.ErrorCode;
import com.teamrefund.gre.service.email.EmailDraftTransactionService.SendClaim;
import com.teamrefund.gre.service.gmail.GmailConnectionService;
import com.teamrefund.gre.service.gmail.GmailSendService;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class EmailDraftWorkflowTest {
  private static final long DRAFT_ID = 7;
  private static final String LOGIN_ID = "buyer";

  private final EmailDraftDao dao = mock(EmailDraftDao.class);
  private final EmailSendAttemptDao sendAttempts = mock(EmailSendAttemptDao.class);
  private final GmailConnectionService connections = mock(GmailConnectionService.class);
  private final CaseDao cases = mock(CaseDao.class);
  private final CaseStatusHistoryDao histories = mock(CaseStatusHistoryDao.class);
  private final CaseEmailDao caseEmails = mock(CaseEmailDao.class);
  private final EmailDraftTransactionService transactions =
      new EmailDraftTransactionService(
          dao, sendAttempts, caseEmails, connections, cases, histories);

  @BeforeEach
  void lockCaseInWaitingSendState() {
    when(dao.lockOwnedCaseStatusForDraft(DRAFT_ID, LOGIN_ID)).thenReturn("WAITING_SEND");
  }

  @Test
  void onlyDraftsAwaitingApprovalAreEligible() {
    var sent = new EmailDraftSummary(1L, "Sent", "SENT", Instant.EPOCH);
    var finalized = new EmailDraftSummary(4L, "Approved", "FINALIZED", Instant.EPOCH);
    var pending = new EmailDraftSummary(3L, "Pending", "DRAFT", Instant.EPOCH);
    when(dao.findSummariesByCaseId(10))
        .thenReturn(List.of())
        .thenReturn(List.of(sent))
        .thenReturn(List.of(pending, finalized))
        .thenReturn(List.of(sent, pending));

    assertThat(transactions.hasLatestDraftAwaitingApproval(10)).isFalse();
    assertThat(transactions.hasLatestDraftAwaitingApproval(10)).isFalse();
    assertThat(transactions.hasLatestDraftAwaitingApproval(10)).isFalse();
    assertThat(transactions.hasLatestDraftAwaitingApproval(10)).isTrue();
  }

  @Test
  void approvalSavesEditsWithoutCallingGmail() {
    var draft = draft();
    var request = new EmailDraftContentRequest();
    request.setTo("seller@example.test");
    request.setSubject("Updated");
    request.setBody("Updated body");
    var savedAt = Instant.parse("2026-11-26T00:00:00Z");
    when(dao.lockOwnedDraft(DRAFT_ID, LOGIN_ID)).thenReturn(draft);
    when(dao.updateDraft(DRAFT_ID, request.getTo(), request.getSubject(), request.getBody()))
        .thenReturn(savedAt);
    when(cases.updateStatusForLatestDraft(10, DRAFT_ID, "WAITING_APPROVAL", "WAITING_SEND"))
        .thenReturn(1);
    when(histories.insertHistory(eq(10L), eq("WAITING_SEND"), anyString())).thenReturn(1);

    assertThat(transactions.approveDraft(LOGIN_ID, DRAFT_ID, request)).isEqualTo(savedAt);

    verify(dao, never()).updateDraftStatus(anyLong(), any(EmailDraftStatus.class));
    verify(histories).insertHistory(eq(10L), eq("WAITING_SEND"), anyString());
    verifyNoInteractions(connections);
  }

  @Test
  void reopensAnApprovedDraftWithoutChangingItsContents() {
    var approved = draft();
    approved.setStatus(EmailDraftStatus.FINALIZED);
    var reopened = draft();
    when(dao.lockOwnedDraft(DRAFT_ID, LOGIN_ID)).thenReturn(approved);
    when(dao.findOwnedDraft(DRAFT_ID, LOGIN_ID)).thenReturn(reopened);
    when(dao.findAttachmentEvidenceIds(DRAFT_ID)).thenReturn(List.of(2L));
    when(cases.updateStatusForLatestDraft(10, DRAFT_ID, "WAITING_SEND", "WAITING_APPROVAL"))
        .thenReturn(1);
    when(histories.insertHistory(eq(10L), eq("WAITING_APPROVAL"), anyString())).thenReturn(1);

    var result = transactions.reopenDraft(LOGIN_ID, DRAFT_ID);

    assertThat(result.getDraft()).isSameAs(reopened);
    assertThat(result.getAttachmentEvidenceIds()).containsExactly(2L);
    verify(dao).updateDraftStatus(DRAFT_ID, EmailDraftStatus.DRAFT);
    verify(histories).insertHistory(eq(10L), eq("WAITING_APPROVAL"), anyString());
    verifyNoInteractions(connections);
  }

  @Test
  void rejectsReopeningAfterASendAttempt() {
    var approved = draft();
    approved.setStatus(EmailDraftStatus.FINALIZED);
    when(dao.lockOwnedDraft(DRAFT_ID, LOGIN_ID)).thenReturn(approved);
    when(dao.findAttempt(DRAFT_ID)).thenReturn(attempt(EmailSendStatus.UNKNOWN));

    assertThatThrownBy(() -> transactions.reopenDraft(LOGIN_ID, DRAFT_ID))
        .isInstanceOfSatisfying(
            BusinessException.class,
            error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.INVALID_CASE_STATE));

    verify(dao, never()).updateDraftStatus(anyLong(), any(EmailDraftStatus.class));
  }

  @Test
  void sendClaimsAnApprovedDraft() {
    var draft = draft();
    draft.setStatus(EmailDraftStatus.FINALIZED);
    var connection = new GmailConnection();
    connection.setId(3L);
    connection.setStatus(GmailConnectionStatus.CONNECTED);
    connection.setGoogleEmail("buyer@example.test");
    var attempt = attempt(EmailSendStatus.SENDING);
    when(dao.lockOwnedDraft(DRAFT_ID, LOGIN_ID)).thenReturn(draft);
    when(dao.findAttempt(DRAFT_ID)).thenReturn(null, attempt);
    when(connections.getConnection(LOGIN_ID)).thenReturn(connection);
    when(dao.insertSendAttempt(eq(DRAFT_ID), eq(3L), eq("click-123"), anyString())).thenReturn(1);

    var claim = transactions.claimSend(LOGIN_ID, DRAFT_ID, "click-123", null, null);

    assertThat(claim.attempt()).isSameAs(attempt);
    assertThat(claim.replyTarget()).isNull();
    verifyNoInteractions(caseEmails);
    var order = inOrder(dao);
    order.verify(dao).lockOwnedCaseStatusForDraft(DRAFT_ID, LOGIN_ID);
    order.verify(dao).lockOwnedDraft(DRAFT_ID, LOGIN_ID);
    order.verify(dao).insertSendAttempt(eq(DRAFT_ID), eq(3L), eq("click-123"), anyString());
  }

  @Test
  void retryPreservesReplyThreadForTheFailedAttemptSeenByTheUser() {
    var draft = draft();
    draft.setStatus(EmailDraftStatus.FINALIZED);
    var connection = new GmailConnection();
    connection.setId(3L);
    connection.setStatus(GmailConnectionStatus.CONNECTED);
    connection.setGoogleEmail("buyer@example.test");
    var failed = attempt(EmailSendStatus.FAILED);
    failed.setAttemptId(4L);
    failed.setAttemptCount(2);
    failed.setGmailThreadId("existing-thread");
    var target = new GmailReplyTarget("existing-thread", "original-message");
    var sending = attempt(EmailSendStatus.SENDING);
    when(dao.lockOwnedDraft(DRAFT_ID, LOGIN_ID)).thenReturn(draft);
    when(dao.findAttempt(DRAFT_ID)).thenReturn(failed, failed, sending);
    when(connections.getConnection(LOGIN_ID)).thenReturn(connection);
    when(caseEmails.findReplyTargets(10L, 3L, "seller@example.test", "existing-thread", 1, 0))
        .thenReturn(List.of(target));
    when(sendAttempts.reserveRetry(4L, 2, 3L)).thenReturn(1);

    assertThat(transactions.claimSend(LOGIN_ID, DRAFT_ID, null, null, 1).shouldSend()).isFalse();
    var claim = transactions.claimSend(LOGIN_ID, DRAFT_ID, null, null, 2);

    assertThat(claim.shouldSend()).isTrue();
    assertThat(claim.attempt()).isSameAs(sending);
    assertThat(claim.replyTarget()).isSameAs(target);
    verify(sendAttempts).reserveRetry(4L, 2, 3L);
  }

  @Test
  void recordsReplyThreadWhenSendFails() {
    var sending = attempt(EmailSendStatus.SENDING);
    sending.setAttemptId(4L);
    var target = new GmailReplyTarget("existing-thread", "original-message");
    var claim = new SendClaim(sending, draft(), new GmailConnection(), List.of(), target);
    when(dao.updateAttempt(
            4L,
            EmailSendStatus.FAILED,
            null,
            target.threadId(),
            ErrorCode.EMAIL_SEND_FAILED.getCode()))
        .thenReturn(1);

    transactions.recordSendFailure(claim, ErrorCode.EMAIL_SEND_FAILED);

    verify(dao)
        .updateAttempt(
            4L,
            EmailSendStatus.FAILED,
            null,
            target.threadId(),
            ErrorCode.EMAIL_SEND_FAILED.getCode());
  }

  @Test
  void sendRejectsAnUnapprovedDraftBeforeCallingGmail() {
    when(dao.lockOwnedDraft(DRAFT_ID, LOGIN_ID)).thenReturn(draft());
    var gmail = mock(GmailSendService.class);

    assertThatThrownBy(
            () ->
                new EmailDraftSendService(transactions, gmail)
                    .send(LOGIN_ID, DRAFT_ID, "key", null, null))
        .isInstanceOfSatisfying(
            BusinessException.class,
            error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.INVALID_CASE_STATE));

    verifyNoInteractions(gmail, connections);
  }

  @Test
  void rejectsNewSendWhileCaseIsAnalyzing() {
    var draft = draft();
    draft.setStatus(EmailDraftStatus.FINALIZED);
    when(dao.lockOwnedCaseStatusForDraft(DRAFT_ID, LOGIN_ID)).thenReturn("ANALYZING");
    when(dao.lockOwnedDraft(DRAFT_ID, LOGIN_ID)).thenReturn(draft);

    assertThatThrownBy(() -> transactions.claimSend(LOGIN_ID, DRAFT_ID, "key", null, null))
        .isInstanceOfSatisfying(
            BusinessException.class,
            error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.INVALID_CASE_STATE));

    verifyNoInteractions(connections);
    verify(dao, never()).insertSendAttempt(anyLong(), anyLong(), anyString(), anyString());
  }

  @Test
  void repeatedRequestsReturnTheExistingAttemptWithoutCallingGmail() {
    var existing = attempt(EmailSendStatus.UNKNOWN);
    existing.setAttemptCount(1);
    when(dao.lockOwnedDraft(DRAFT_ID, LOGIN_ID)).thenReturn(draft());
    when(dao.findAttempt(DRAFT_ID)).thenReturn(existing);
    var gmail = mock(GmailSendService.class);

    assertThat(
            new EmailDraftSendService(transactions, gmail)
                .send(LOGIN_ID, DRAFT_ID, "new-key", null, 1))
        .isSameAs(existing);

    verifyNoInteractions(gmail, connections);
  }

  @Test
  void retriesOnlyTheMatchingFailedAttempt() {
    var approved = draft();
    approved.setStatus(EmailDraftStatus.FINALIZED);
    var connection = new GmailConnection();
    connection.setId(3L);
    connection.setStatus(GmailConnectionStatus.CONNECTED);
    connection.setGoogleEmail("buyer@example.test");
    var failed = attempt(EmailSendStatus.FAILED);
    failed.setAttemptId(4L);
    failed.setAttemptCount(1);
    var sending = attempt(EmailSendStatus.SENDING);
    sending.setAttemptCount(2);
    var failedAgain = attempt(EmailSendStatus.FAILED);
    failedAgain.setAttemptCount(2);
    when(dao.lockOwnedDraft(DRAFT_ID, LOGIN_ID)).thenReturn(approved);
    when(dao.findAttempt(DRAFT_ID)).thenReturn(failed, failed, sending, failedAgain);
    when(connections.getConnection(LOGIN_ID)).thenReturn(connection);
    when(sendAttempts.reserveRetry(4L, 1, 3L)).thenReturn(1);

    assertThat(transactions.claimSend(LOGIN_ID, DRAFT_ID, "initial", null, null).shouldSend())
        .isFalse();
    assertThat(transactions.claimSend(LOGIN_ID, DRAFT_ID, "retry", null, 1).shouldSend()).isTrue();
    assertThat(transactions.claimSend(LOGIN_ID, DRAFT_ID, "retry", null, 1).shouldSend()).isFalse();

    verify(sendAttempts).reserveRetry(4L, 1, 3L);
    verify(dao, never()).insertSendAttempt(anyLong(), anyLong(), anyString(), anyString());
  }

  @Test
  void confirmedSendUpdatesDraftAndCaseTimeline() {
    var sending = attempt(EmailSendStatus.SENDING);
    sending.setAttemptId(4L);
    var connection = new GmailConnection();
    connection.setId(3L);
    connection.setGoogleEmail("buyer@example.test");
    var claim = new SendClaim(sending, draft(), connection, List.of());
    var sent = new GmailSendService.SentMessage("message", "thread");
    var item = new Case();
    item.setId(10L);
    item.setUserId(11L);
    when(cases.findById(10)).thenReturn(item);
    when(cases.lockByIdAndUserId(10, 11)).thenReturn(item);
    when(dao.updateAttempt(4L, EmailSendStatus.SENT, "message", "thread", null)).thenReturn(1);
    when(caseEmails.upsertCaseThread(10, 3, "thread")).thenReturn(8L);
    when(cases.updateStatusForLatestDraft(10, DRAFT_ID, "WAITING_SEND", "IN_PROGRESS"))
        .thenReturn(1);
    when(histories.insertHistory(eq(10L), eq("IN_PROGRESS"), anyString())).thenReturn(1);

    transactions.recordSent(claim, sent);

    var order = inOrder(cases, dao);
    order.verify(cases).lockByIdAndUserId(10, 11);
    order.verify(dao).updateAttempt(4L, EmailSendStatus.SENT, "message", "thread", null);
    order.verify(dao).updateDraftStatus(DRAFT_ID, EmailDraftStatus.SENT);
    verify(caseEmails).insertMessage(eq(8L), any());
    verify(histories).insertHistory(eq(10L), eq("IN_PROGRESS"), anyString());
  }

  @Test
  void uncertainGmailResponseIsPersistedAsUnknown() {
    var tx = mock(EmailDraftTransactionService.class);
    var gmail = mock(GmailSendService.class);
    var sending = attempt(EmailSendStatus.SENDING);
    sending.setMessageIdHeader("<gre@example.test>");
    var claim = new SendClaim(sending, draft(), new GmailConnection(), List.of());
    var unknown = attempt(EmailSendStatus.UNKNOWN);
    when(tx.claimSend(LOGIN_ID, DRAFT_ID, null, null, null)).thenReturn(claim);
    when(gmail.send(
            LOGIN_ID,
            claim.connection(),
            claim.draft(),
            claim.attachments(),
            sending.getMessageIdHeader(),
            null))
        .thenThrow(new BusinessException(ErrorCode.EMAIL_SEND_UNCONFIRMED));
    when(tx.recordSendFailure(claim, ErrorCode.EMAIL_SEND_UNCONFIRMED)).thenReturn(unknown);

    assertThat(new EmailDraftSendService(tx, gmail).send(LOGIN_ID, DRAFT_ID, null, null, null))
        .isSameAs(unknown);
  }

  private EmailDraftRow draft() {
    var draft = new EmailDraftRow();
    draft.setId(DRAFT_ID);
    draft.setCaseId(10);
    draft.setStatus(EmailDraftStatus.DRAFT);
    draft.setRecipientEmail("seller@example.test");
    draft.setSubject("Refund request");
    draft.setBody("Please refund this order.");
    return draft;
  }

  private EmailSendAttempt attempt(EmailSendStatus status) {
    var attempt = new EmailSendAttempt();
    attempt.setDraftId(DRAFT_ID);
    attempt.setStatus(status);
    return attempt;
  }
}
