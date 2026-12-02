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
  private final CaseLifecycleService service =
      new CaseLifecycleService(users, cases, histories, messages, runDao, runs);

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
