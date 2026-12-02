package com.teamrefund.gre.service.orchestrator.run;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.teamrefund.gre.ai.orchestrator.OrchestratorEngine;
import com.teamrefund.gre.ai.orchestrator.RequiredInformation;
import com.teamrefund.gre.dao.cases.CaseDao;
import com.teamrefund.gre.dao.cases.CaseInteractionDao;
import com.teamrefund.gre.dao.cases.CaseStatusHistoryDao;
import com.teamrefund.gre.dao.orchestrator.OrchestratorRunDao;
import com.teamrefund.gre.entity.cases.Case;
import com.teamrefund.gre.entity.orchestrator.OrchestratorRun;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class OrchestratorCompletionServiceTest {
  private final CaseDao cases = mock(CaseDao.class);
  private final CaseInteractionDao interactions = mock(CaseInteractionDao.class);
  private final CaseStatusHistoryDao histories = mock(CaseStatusHistoryDao.class);
  private final OrchestratorRunDao runs = mock(OrchestratorRunDao.class);
  private final OrchestratorCompletionService service =
      new OrchestratorCompletionService(
          cases, interactions, histories, runs, JsonMapper.builder().build());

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
    when(cases.findById(7)).thenReturn(refundCase);
    when(cases.lockByIdAndUserId(7, 2)).thenReturn(refundCase);
  }

  @Test
  void persistsQuestionBeforeCaseTransitionAndRunCompletion() {
    prepare("PROCESSING");
    when(interactions.insertInteraction(any())).thenReturn(1);
    when(cases.updateStatus(7, 2, "NEED_USER_INFO")).thenReturn(1);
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
        .isInstanceOf(IllegalArgumentException.class);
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
        .isInstanceOf(IllegalArgumentException.class);
    verifyNoInteractions(interactions, histories);
    verify(cases, never()).updateStatus(anyLong(), anyLong(), anyString());
    verify(runs, never()).markCompleted(anyLong(), anyString(), anyString());
  }
}
