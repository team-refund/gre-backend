package com.teamrefund.gre.service.orchestrator.run;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.teamrefund.gre.dao.cases.CaseDao;
import com.teamrefund.gre.dao.cases.CaseInteractionDao;
import com.teamrefund.gre.dao.cases.CaseStatusHistoryDao;
import com.teamrefund.gre.dao.email.EmailSendAttemptDao;
import com.teamrefund.gre.dao.orchestrator.OrchestratorRunDao;
import com.teamrefund.gre.entity.cases.Case;
import com.teamrefund.gre.entity.orchestrator.OrchestratorRun;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.exception.ErrorCode;
import com.teamrefund.gre.service.auth.ActiveUserService;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.ApplicationEventPublisher;

class OrchestratorRunRetryTest {
  private final ActiveUserService users = mock(ActiveUserService.class);
  private final CaseDao cases = mock(CaseDao.class);
  private final CaseStatusHistoryDao histories = mock(CaseStatusHistoryDao.class);
  private final EmailSendAttemptDao sendAttempts = mock(EmailSendAttemptDao.class);
  private final OrchestratorRunDao runs = mock(OrchestratorRunDao.class);
  private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);

  private final OrchestratorRunService service =
      new OrchestratorRunService(
          runs, events, mock(CaseInteractionDao.class), users, cases, histories, sendAttempts);
  private OrchestratorRun failed;
  private Case refundCase;

  private OrchestratorRun run(long id, String status) {
    var run = new OrchestratorRun();
    run.setId(id);
    run.setCaseId(7L);
    run.setTriggerType("CASE_CREATED");
    run.setOrchestratorRunsStatus(status);
    return run;
  }

  @BeforeEach
  void prepare() {
    failed = run(11, "FAILED");
    failed.setErrorMessage("AI_RESPONSE_INVALID");
    refundCase = new Case();
    refundCase.setCasesStatus("ANALYZING");
    when(users.requireActiveUserId("test1")).thenReturn(5L);
    when(runs.findOwnedById(11, "test1")).thenReturn(failed);
    when(cases.lockByIdAndUserId(7, 5)).thenReturn(refundCase);
    when(runs.findLatestByCaseId(7)).thenReturn(failed);
  }

  @ParameterizedTest
  @ValueSource(strings = {"AI_RESPONSE_INVALID", "AI_REQUEST_FAILED"})
  void registersNewRunWithoutChangingFailedRun(String code) {
    failed.setErrorMessage(code);
    var next = run(12, "PENDING");
    when(runs.insertPending(any()))
        .thenAnswer(
            call -> {
              OrchestratorRun inserted = call.getArgument(0);
              inserted.setId(12L);
              return 1;
            });
    assertThat(service.retry("test1", 11).getId()).isEqualTo(next.getId());
    assertThat(failed.getOrchestratorRunsStatus()).isEqualTo("FAILED");
    verifyNoInteractions(histories);
  }

  @Test
  void registersNewRunForCompletedAnalysisAndPreservesItsResult() {
    failed.setOrchestratorRunsStatus("COMPLETED");
    failed.setResultData("{\"result\":{}}");
    refundCase.setCasesStatus("IN_PROGRESS");
    when(runs.insertPending(any()))
        .thenAnswer(
            call -> {
              OrchestratorRun inserted = call.getArgument(0);
              inserted.setId(12L);
              return 1;
            });

    var next = service.retry("test1", 11L);

    assertThat(next.getId()).isEqualTo(12L);
    assertThat(next.getTriggerKey()).isEqualTo("retry:11");
    assertThat(failed.getOrchestratorRunsStatus()).isEqualTo("COMPLETED");
    assertThat(failed.getResultData()).isEqualTo("{\"result\":{}}");
    verify(cases, never()).updateStatus(anyLong(), anyLong(), anyString());
    verify(histories).insertHistory(7L, "IN_PROGRESS", "분석 재실행을 요청했습니다.");
  }

  @Test
  void rejectsRetryWhileEmailSendIsUnsettled() {
    failed.setOrchestratorRunsStatus("COMPLETED");
    refundCase.setCasesStatus("WAITING_SEND");
    when(sendAttempts.hasUnsettledSendAttempt(7L)).thenReturn(true);

    assertConflict();

    var order = inOrder(cases, sendAttempts);
    order.verify(cases).lockByIdAndUserId(7L, 5L);
    order.verify(sendAttempts).hasUnsettledSendAttempt(7L);
    verify(cases, never()).updateStatus(anyLong(), anyLong(), anyString());
    verifyNoInteractions(histories);
  }

  @Test
  void repeatedRequestReturnsExistingRetry() {
    var next = run(12, "PROCESSING");
    when(runs.findByTrigger(7, "CASE_CREATED", "retry:11")).thenReturn(next);
    when(runs.findLatestByCaseId(7)).thenReturn(next);
    assertThat(service.retry("test1", 11).getId()).isEqualTo(next.getId());
    verify(runs, never()).insertPending(any());
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "ORCHESTRATOR_EXECUTION_FAILED",
        "CASE_REVIEW_FAILED",
        "POLICY_REVIEW_FAILED",
        "FORBIDDEN"
      })
  void rejectsNonRecoverableErrors(String code) {
    failed.setErrorMessage(code);
    assertConflict();
  }

  @ParameterizedTest
  @ValueSource(strings = {"PENDING", "PROCESSING"})
  void restartsActiveRunAndPublishesItsCancellation(String status) {
    when(runs.findLatestByCaseId(7)).thenReturn(run(11, status));
    when(runs.insertPending(any()))
        .thenAnswer(
            call -> {
              OrchestratorRun inserted = call.getArgument(0);
              inserted.setId(12L);
              return 1;
            });
    when(runs.cancelOtherActiveRuns(7, 12)).thenReturn(List.of(11L));

    var next = service.retry("test1", 11);

    assertThat(next.getId()).isEqualTo(12L);
    assertThat(next.getOrchestratorRunsStatus()).isEqualTo("PENDING");
    assertThat(next.getTriggerKey()).isEqualTo("retry:11");
    var order = inOrder(runs, events);
    order.verify(runs).insertPending(next);
    order.verify(runs).cancelOtherActiveRuns(7, 12);
    order.verify(events).publishEvent(new OrchestratorRunQueuedEvent(12, List.of(11L)));
  }

  @Test
  void rejectsCancelledRunEvenWhenInitiallyReadAsProcessing() {
    failed.setOrchestratorRunsStatus("PROCESSING");
    when(runs.findLatestByCaseId(7)).thenReturn(run(11, "CANCELLED"));
    assertConflict();
  }

  @Test
  void rejectsOldFailureAfterAnotherRunWasRegistered() {
    when(runs.findLatestByCaseId(7)).thenReturn(run(13, "PENDING"));
    assertConflict();
  }

  @ParameterizedTest
  @ValueSource(strings = {"CLOSED", "RESOLVED"})
  void rejectsInactiveCase(String status) {
    refundCase.setCasesStatus(status);
    assertConflict();
  }

  @Test
  void rejectsOtherOwnersBeforeLockingCase() {
    when(runs.findOwnedById(11, "test1")).thenReturn(null);
    assertThatThrownBy(() -> service.retry("test1", 11))
        .isInstanceOfSatisfying(
            BusinessException.class,
            error ->
                assertThat(error.getErrorCode()).isEqualTo(ErrorCode.ORCHESTRATOR_RUN_NOT_FOUND));
    verifyNoInteractions(cases);
    verify(runs, never()).insertPending(any());
  }

  private void assertConflict() {
    assertThatThrownBy(() -> service.retry("test1", 11))
        .isInstanceOfSatisfying(
            BusinessException.class,
            error ->
                assertThat(error.getErrorCode()).isEqualTo(ErrorCode.ORCHESTRATOR_RETRY_CONFLICT));
    verify(runs, never()).insertPending(any());
  }
}
