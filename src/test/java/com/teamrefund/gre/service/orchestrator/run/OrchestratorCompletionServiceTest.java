package com.teamrefund.gre.service.orchestrator.run;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.teamrefund.gre.ai.email.EmailDraftResult;
import com.teamrefund.gre.ai.orchestrator.AgentResultStatus;
import com.teamrefund.gre.ai.orchestrator.OrchestratorEngine;
import com.teamrefund.gre.ai.orchestrator.RequiredInformation;
import com.teamrefund.gre.dao.cases.CaseDao;
import com.teamrefund.gre.dao.cases.CaseInteractionDao;
import com.teamrefund.gre.dao.cases.CaseStatusHistoryDao;
import com.teamrefund.gre.dao.orchestrator.OrchestratorRunDao;
import com.teamrefund.gre.entity.cases.Case;
import com.teamrefund.gre.entity.orchestrator.OrchestratorRun;
import com.teamrefund.gre.exception.AgentException;
import com.teamrefund.gre.service.email.EmailDraftTransactionService;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class OrchestratorCompletionServiceTest {
  private final CaseDao cases = mock(CaseDao.class);
  private final CaseInteractionDao interactions = mock(CaseInteractionDao.class);
  private final CaseStatusHistoryDao histories = mock(CaseStatusHistoryDao.class);
  private final OrchestratorRunDao runs = mock(OrchestratorRunDao.class);
  private final EmailDraftTransactionService drafts = mock(EmailDraftTransactionService.class);
  private final OrchestratorCompletionService service =
      new OrchestratorCompletionService(
          cases, interactions, histories, runs, JsonMapper.builder().build(), drafts);

  private void prepare(String status) {
    var run = new OrchestratorRun();
    run.setId(1L);
    run.setCaseId(7L);
    run.setOrchestratorRunsStatus(status);
    when(runs.findById(1)).thenReturn(run);
    when(runs.lockById(1)).thenReturn(run);
    var refundCase = new Case();
    refundCase.setId(7L);
    refundCase.setUserId(2L);
    refundCase.setCasesStatus("ANALYZING");
    refundCase.setMerchantEmail("seller@example.com");
    when(cases.findById(7)).thenReturn(refundCase);
    when(cases.lockByIdAndUserId(7, 2)).thenReturn(refundCase);
  }

  @Test
  void completesApprovalDecisionAndClosesPreviousQuestions() {
    prepare("PROCESSING");
    runs.lockById(1).setTriggerKey("retry:10");
    when(drafts.hasLatestDraftAwaitingApproval(7)).thenReturn(true);
    when(cases.updateStatus(7, 2, "WAITING_APPROVAL")).thenReturn(1);
    when(histories.insertHistory(eq(7L), eq("WAITING_APPROVAL"), anyString())).thenReturn(1);
    when(runs.markCompleted(eq(1L), eq("WAIT_FOR_APPROVAL"), anyString())).thenReturn(1);

    service.complete(1, new OrchestratorEngine.Result("WAIT_FOR_APPROVAL", "{}"), List.of());

    var order = inOrder(interactions, cases, runs);
    order.verify(interactions).cancelPendingByCaseId(7);
    order.verify(cases).updateStatus(7, 2, "WAITING_APPROVAL");
    order.verify(runs).markCompleted(eq(1L), eq("WAIT_FOR_APPROVAL"), anyString());
  }

  @Test
  void rejectsApprovalWithoutAnApprovableDraftBeforeChangingCaseOrQuestions() {
    prepare("PROCESSING");
    runs.lockById(1).setTriggerKey("retry:10");

    assertThatThrownBy(
            () ->
                service.complete(
                    1, new OrchestratorEngine.Result("WAIT_FOR_APPROVAL", "{}"), List.of()))
        .isInstanceOf(AgentException.class)
        .hasFieldOrPropertyWithValue("safeErrorCode", "AI_RESPONSE_INVALID");

    verify(drafts).hasLatestDraftAwaitingApproval(7);
    verifyNoInteractions(interactions, histories);
    verify(cases, never()).updateStatus(anyLong(), anyLong(), anyString());
    verify(runs, never()).markCompleted(anyLong(), anyString(), anyString());
  }

  @Test
  void leavesAnalysisWhenReliefDocumentsAreRecommended() {
    prepare("PROCESSING");
    when(cases.updateStatus(7, 2, "IN_PROGRESS")).thenReturn(1);
    when(histories.insertHistory(eq(7L), eq("IN_PROGRESS"), anyString())).thenReturn(1);
    when(runs.markCompleted(eq(1L), eq("PREPARE_RELIEF_DOCUMENTS"), anyString())).thenReturn(1);

    service.complete(1, new OrchestratorEngine.Result("PREPARE_RELIEF_DOCUMENTS", "{}"), List.of());

    verify(cases).updateStatus(7, 2, "IN_PROGRESS");
  }

  @Test
  void movesCaseToWaitingRefundWhenUserMustConfirmRefund() {
    prepare("PROCESSING");
    when(cases.updateStatus(7, 2, "WAITING_REFUND")).thenReturn(1);
    when(histories.insertHistory(eq(7L), eq("WAITING_REFUND"), anyString())).thenReturn(1);
    when(runs.markCompleted(eq(1L), eq("REQUEST_REFUND_CONFIRMATION"), anyString())).thenReturn(1);

    service.complete(
        1,
        new OrchestratorEngine.Result(
            "REQUEST_REFUND_CONFIRMATION", "{\"decision\":{\"reason\":\"???? ?? ??? ??????.\"}}"),
        List.of());

    var order = inOrder(cases, histories, runs);
    order.verify(cases).updateStatus(7, 2, "WAITING_REFUND");
    order.verify(histories).insertHistory(7L, "WAITING_REFUND", "???? ?? ??? ??????.");
    order.verify(runs).markCompleted(eq(1L), eq("REQUEST_REFUND_CONFIRMATION"), anyString());
  }

  @Test
  void savesDraftAndRecordsItsIdBeforeCompletingRun() {
    prepare("PROCESSING");
    var draft =
        new EmailDraftResult(
            7L,
            AgentResultStatus.COMPLETED,
            "REFUND_REQUEST",
            "seller@example.com",
            "subject",
            "body",
            List.of(),
            "summary",
            List.of(),
            null);
    var json = JsonMapper.builder().build();
    String summary = "Order and payment details.\n\nSeller response and refund status.";
    var result =
        new OrchestratorEngine.Result(
            "DRAFT_EMAIL",
            json.createObjectNode()
                .set("caseReviewResult", json.createObjectNode().put("summary", summary))
                .toString());
    result.setEmailDraft(draft);
    when(drafts.saveGeneratedDraft(draft)).thenReturn(24L);
    when(cases.updateStatus(7, 2, "WAITING_APPROVAL")).thenReturn(1);
    when(histories.insertHistory(eq(7L), eq("WAITING_APPROVAL"), anyString())).thenReturn(1);
    when(runs.markCompleted(eq(1L), eq("DRAFT_EMAIL"), anyString())).thenReturn(1);

    service.complete(1, result, List.of());

    var order = inOrder(drafts, cases, runs);
    order.verify(drafts).saveGeneratedDraft(draft);
    order.verify(cases).updateStatus(7, 2, "WAITING_APPROVAL");
    order
        .verify(runs)
        .markCompleted(
            eq(1L),
            eq("DRAFT_EMAIL"),
            argThat(
                snapshot ->
                    snapshot.contains("\"emailDraftId\":24")
                        && !snapshot.contains("seller@example.com")
                        && summary.equals(
                            json.readTree(snapshot)
                                .at("/result/caseReviewResult/summary")
                                .asText())));
  }

  @Test
  void persistsQuestionBeforeCaseTransitionAndRunCompletion() {
    prepare("PROCESSING");
    when(interactions.insertInteraction(any())).thenReturn(1);
    when(cases.updateStatus(7, 2, "NEED_USER_INFO")).thenReturn(1);
    when(histories.insertHistory(7L, "NEED_USER_INFO", "?? ??? ?? ??? ??????.")).thenReturn(1);
    when(runs.markCompleted(eq(1L), eq("REQUEST_USER_INFO"), anyString())).thenReturn(1);
    var question = new RequiredInformation("receipt", "Receipt?", "FILE_UPLOAD", List.of(), true);
    service.complete(
        1, new OrchestratorEngine.Result("REQUEST_USER_INFO", "{}", List.of(question)), List.of());

    var order = inOrder(interactions, cases, histories, runs);
    order
        .verify(interactions)
        .insertInteraction(
            argThat(
                item ->
                    item.getCaseId() == 7
                        && item.getRunId() == 1
                        && "FILE_UPLOAD".equals(item.getInteractionType())));
    order.verify(cases).updateStatus(7, 2, "NEED_USER_INFO");
    order.verify(histories).insertHistory(eq(7L), eq("NEED_USER_INFO"), anyString());
    order.verify(runs).markCompleted(eq(1L), eq("REQUEST_USER_INFO"), contains("receipt"));
  }

  @Test
  void completedRunDoesNotCreateDuplicateQuestions() {
    prepare("COMPLETED");
    service.complete(1, new OrchestratorEngine.Result("REQUEST_USER_INFO", "{}"), List.of());
    verifyNoInteractions(interactions, histories);
    verify(runs, never()).markCompleted(anyLong(), any(), any());
  }

  @Test
  void rejectsMissingQuestionsBeforeWriting() {
    prepare("PROCESSING");
    assertThatThrownBy(
            () ->
                service.complete(
                    1, new OrchestratorEngine.Result("REQUEST_USER_INFO", "{}"), List.of()))
        .isInstanceOf(AgentException.class);
    verifyNoInteractions(interactions, histories);
  }

  @Test
  void rejectsMultipleQuestionsBeforeWriting() {
    prepare("PROCESSING");
    var receipt = new RequiredInformation("receipt", "Receipt?", "FILE_UPLOAD", List.of(), true);
    var delivery = new RequiredInformation("delivery", "Delivery?", "TEXT", List.of(), true);
    assertThatThrownBy(
            () ->
                service.complete(
                    1,
                    new OrchestratorEngine.Result(
                        "REQUEST_USER_INFO", "{}", List.of(receipt, delivery)),
                    List.of()))
        .isInstanceOf(AgentException.class);
    verifyNoInteractions(interactions, histories);
    verify(cases, never()).updateStatus(anyLong(), anyLong(), anyString());
    verify(runs, never()).markCompleted(anyLong(), anyString(), anyString());
  }
}
