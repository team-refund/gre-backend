package com.teamrefund.gre.service.community;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.teamrefund.gre.ai.community.CommunityPostDraftAgent;
import com.teamrefund.gre.dao.cases.CaseDao;
import com.teamrefund.gre.dao.cases.CaseStatusHistoryDao;
import com.teamrefund.gre.dao.orchestrator.OrchestratorRunDao;
import com.teamrefund.gre.entity.cases.Case;
import com.teamrefund.gre.entity.cases.CaseStatusHistory;
import com.teamrefund.gre.entity.orchestrator.OrchestratorRun;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.exception.ErrorCode;
import com.teamrefund.gre.service.auth.ActiveUserService;
import com.teamrefund.gre.service.orchestrator.run.OrchestratorRunQueryService;
import java.util.List;
import org.junit.jupiter.api.Test;

class CommunityPostDraftServiceTest {
  private final ActiveUserService users = mock(ActiveUserService.class);
  private final CaseDao cases = mock(CaseDao.class);
  private final CaseStatusHistoryDao histories = mock(CaseStatusHistoryDao.class);
  private final OrchestratorRunDao runs = mock(OrchestratorRunDao.class);
  private final OrchestratorRunQueryService query = mock(OrchestratorRunQueryService.class);
  private final CommunityPostDraftService service =
      new CommunityPostDraftService(
          users, cases, histories, runs, query, mock(CommunityPostDraftAgent.class));

  @Test
  void unownedCaseIsRejectedBeforeReadingSummary() {
    when(users.requireActiveUserId("user")).thenReturn(2L);
    var failure = assertThrows(BusinessException.class, () -> service.getDraftSource("user", 10));
    assertEquals(ErrorCode.CASE_NOT_FOUND, failure.getErrorCode());
    verify(cases).findByIdAndUserId(10, 2);
    verifyNoInteractions(histories, runs, query);
  }

  @Test
  void returnsCurrentCaseStatusSummaryAndHistoryInChronologicalOrder() {
    prepareOwnedCase();
    var run = new OrchestratorRun();
    when(runs.findLatestByCaseId(10)).thenReturn(run);
    when(query.getCaseSummary(run)).thenReturn("Case summary");
    var registered = new CaseStatusHistory();
    registered.setCaseTimelineStatus("REGISTERED");
    var emailSent = new CaseStatusHistory();
    emailSent.setCaseTimelineStatus("IN_PROGRESS");
    when(histories.findByCaseIdAndUserId(10, 2)).thenReturn(List.of(emailSent, registered));
    var result = service.getDraftSource("user", 10);
    assertEquals(10L, result.getCaseId());
    assertEquals("CLOSED", result.getCaseStatus());
    assertEquals("Case summary", result.getCaseSummary());
    assertEquals(List.of(registered, emailSent), result.getHistories());
  }

  @Test
  void absentRunOrEmptySummaryIsNotReady() {
    prepareOwnedCase();
    assertNotReady();
    verifyNoInteractions(query);
    var run = new OrchestratorRun();
    when(runs.findLatestByCaseId(10)).thenReturn(run);
    when(query.getCaseSummary(run)).thenReturn(" ");
    assertNotReady();
    verifyNoInteractions(histories);
  }

  private void prepareOwnedCase() {
    when(users.requireActiveUserId("user")).thenReturn(2L);
    var item = new Case();
    item.setId(10L);
    item.setCasesStatus("CLOSED");
    when(cases.findByIdAndUserId(10, 2)).thenReturn(item);
  }

  private void assertNotReady() {
    var failure = assertThrows(BusinessException.class, () -> service.getDraftSource("user", 10));
    assertEquals(ErrorCode.COMMUNITY_POST_DRAFT_SOURCE_NOT_READY, failure.getErrorCode());
  }
}
