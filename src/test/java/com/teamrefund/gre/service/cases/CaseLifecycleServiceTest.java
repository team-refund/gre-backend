package com.teamrefund.gre.service.cases;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.teamrefund.gre.dao.cases.CaseDao;
import com.teamrefund.gre.dao.cases.CaseStatusHistoryDao;
import com.teamrefund.gre.dao.gmail.GmailMessageDao;
import com.teamrefund.gre.dao.orchestrator.OrchestratorRunDao;
import com.teamrefund.gre.dto.query.gmail.CaseEmailMessageResult;
import com.teamrefund.gre.entity.cases.Case;
import com.teamrefund.gre.entity.orchestrator.OrchestratorRun;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.service.auth.ActiveUserService;
import com.teamrefund.gre.service.email.EmailDraftTransactionService;
import com.teamrefund.gre.service.orchestrator.run.OrchestratorRunService;
import java.util.List;
import org.junit.jupiter.api.Test;

class CaseLifecycleServiceTest {
  private final ActiveUserService users = mock(ActiveUserService.class);
  private final CaseDao cases = mock(CaseDao.class);
  private final CaseStatusHistoryDao histories = mock(CaseStatusHistoryDao.class);
  private final GmailMessageDao messages = mock(GmailMessageDao.class);
  private final OrchestratorRunDao runDao = mock(OrchestratorRunDao.class);
  private final OrchestratorRunService runs = mock(OrchestratorRunService.class);
  private final EmailDraftTransactionService emailDrafts = mock(EmailDraftTransactionService.class);
  private final CaseLifecycleService service =
      new CaseLifecycleService(users, cases, histories, messages, runDao, runs, emailDrafts);

  @Test
  void preparesFollowUpForApprovalWhenRefundHasNotArrived() {
    var item = caseIn("WAITING_REFUND");
    item.setMerchantEmail("seller@example.test");
    item.setOrderNumber("ORDER-123");
    when(cases.lockByIdAndUserId(7, 2)).thenReturn(item);
    when(histories.insertHistory(eq(7L), anyString(), anyString())).thenReturn(1);
    when(cases.updateStatus(7, 2, "WAITING_APPROVAL")).thenReturn(1);

    assertThat(service.confirmRefund("buyer", 7, false).getCasesStatus())
        .isEqualTo("WAITING_APPROVAL");
    verify(emailDrafts)
        .saveGeneratedDraft(
            argThat(
                draft ->
                    "FOLLOW_UP".equals(draft.getPurpose())
                        && "seller@example.test".equals(draft.getRecipientEmail())
                        && draft.getBody().contains("ORDER-123")));
    assertThatThrownBy(() -> service.confirmRefund("buyer", 7, false))
        .isInstanceOf(BusinessException.class);
    verifyNoMoreInteractions(emailDrafts);
  }

  @Test
  void listsOwnedCaseRunsWithPageOffset() {
    var item = caseIn("IN_PROGRESS");
    var run = new OrchestratorRun();
    when(cases.findByIdAndUserId(7, 2)).thenReturn(item);
    when(runDao.findPageByCaseId(7, 20, 20)).thenReturn(List.of(run));
    when(runDao.countByCaseId(7)).thenReturn(21L);

    var page = service.listRuns("buyer", 7, 1, 20);

    assertThat(page.items()).containsExactly(run);
    assertThat(page.total()).isEqualTo(21L);
  }

  @Test
  void analyzesInboundReplyOnceAndMovesCaseToAnalyzing() {
    caseIn("IN_PROGRESS");
    var message = new CaseEmailMessageResult();
    message.setDirection("INBOUND");
    when(messages.findByCaseIdAndMessageId(7, 23)).thenReturn(message);
    var run = new OrchestratorRun();
    when(runs.findByTrigger(7, "EMAIL_RECEIVED", "23")).thenReturn(null, run);
    when(runs.enqueue(7, "EMAIL_RECEIVED", "23")).thenReturn(run);
    allowTransition("ANALYZING");

    assertThat(service.analyzeReply("buyer", 7, 23)).isSameAs(run);
    assertThat(service.analyzeReply("buyer", 7, 23)).isSameAs(run);

    verify(runs, times(1)).enqueue(7, "EMAIL_RECEIVED", "23");
    verify(cases, times(1)).updateStatus(7, 2, "ANALYZING");
  }

  @Test
  void createsNewRunWhenUserSelectsAnAlreadyAnalyzedReply() {
    caseIn("IN_PROGRESS");
    var message = new CaseEmailMessageResult();
    message.setDirection("INBOUND");
    when(messages.findByCaseIdAndMessageId(7, 23)).thenReturn(message);
    var previous = new OrchestratorRun();
    previous.setId(41L);
    previous.setOrchestratorRunsStatus("COMPLETED");
    var replacement = new OrchestratorRun();
    replacement.setId(42L);
    when(runs.findByTrigger(7, "EMAIL_RECEIVED", "23")).thenReturn(previous);
    when(runs.enqueue(eq(7L), eq("EMAIL_RECEIVED"), startsWith("23:"))).thenReturn(replacement);
    allowTransition("ANALYZING");

    assertThat(service.analyzeSelectedReply("buyer", 7, 23)).isSameAs(replacement);
    verify(runs).enqueue(eq(7L), eq("EMAIL_RECEIVED"), startsWith("23:"));
  }

  @Test
  void repeatedSelectionReturnsTheActiveRunForTheSameReply() {
    caseIn("ANALYZING");
    var message = new CaseEmailMessageResult();
    message.setDirection("INBOUND");
    when(messages.findByCaseIdAndMessageId(7, 23)).thenReturn(message);
    var active = new OrchestratorRun();
    active.setTriggerType("EMAIL_RECEIVED");
    active.setTriggerKey("23:manual");
    active.setOrchestratorRunsStatus("PROCESSING");
    when(runDao.findLatestByCaseId(7)).thenReturn(active);

    assertThat(service.analyzeSelectedReply("buyer", 7, 23)).isSameAs(active);
    verify(runs, never()).enqueue(anyLong(), anyString(), anyString());
  }

  @Test
  void requiresRefundConfirmationBeforeCloseAndAllowsRepeatedConfirmation() {
    caseIn("WAITING_REFUND");
    allowTransition("RESOLVED");
    allowTransition("CLOSED");

    assertThatThrownBy(() -> service.closeCase("buyer", 7)).isInstanceOf(BusinessException.class);
    assertThat(service.confirmRefund("buyer", 7, true).getCasesStatus()).isEqualTo("RESOLVED");
    assertThat(service.confirmRefund("buyer", 7, true).getCasesStatus()).isEqualTo("RESOLVED");
    assertThat(service.closeCase("buyer", 7).getCasesStatus()).isEqualTo("CLOSED");

    verify(cases, times(1)).updateStatus(7, 2, "RESOLVED");
    verify(cases, times(1)).updateStatus(7, 2, "CLOSED");
  }

  private Case caseIn(String status) {
    var item = new Case();
    item.setId(7L);
    item.setUserId(2L);
    item.setCasesStatus(status);
    when(users.requireActiveUserId("buyer")).thenReturn(2L);
    when(cases.lockByIdAndUserId(7, 2)).thenReturn(item);
    return item;
  }

  private void allowTransition(String status) {
    when(cases.updateStatus(7, 2, status)).thenReturn(1);
    when(histories.insertHistory(eq(7L), eq(status), anyString())).thenReturn(1);
  }
}
