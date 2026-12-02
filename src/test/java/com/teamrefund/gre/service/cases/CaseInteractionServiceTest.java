package com.teamrefund.gre.service.cases;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.teamrefund.gre.dao.cases.CaseDao;
import com.teamrefund.gre.dao.cases.CaseEvidenceDao;
import com.teamrefund.gre.dao.cases.CaseInteractionDao;
import com.teamrefund.gre.dao.cases.CaseStatusHistoryDao;
import com.teamrefund.gre.dto.request.cases.CaseInteractionAnswerRequest;
import com.teamrefund.gre.entity.cases.Case;
import com.teamrefund.gre.entity.cases.CaseEvidence;
import com.teamrefund.gre.entity.cases.CaseInteraction;
import com.teamrefund.gre.entity.orchestrator.OrchestratorRun;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.exception.ErrorCode;
import com.teamrefund.gre.service.auth.ActiveUserService;
import com.teamrefund.gre.service.orchestrator.run.OrchestratorRunService;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

class CaseInteractionServiceTest {
  private final ActiveUserService users = mock(ActiveUserService.class);
  private final CaseDao cases = mock(CaseDao.class);
  private final CaseInteractionDao interactions = mock(CaseInteractionDao.class);
  private final CaseEvidenceDao evidences = mock(CaseEvidenceDao.class);
  private final CaseStatusHistoryDao histories = mock(CaseStatusHistoryDao.class);
  private final OrchestratorRunService runs = mock(OrchestratorRunService.class);
  private final JsonMapper json = JsonMapper.builder().build();
  private final CaseInteractionService service =
      new CaseInteractionService(users, cases, interactions, evidences, histories, runs, json);

  private CaseInteraction prepare(String type) {
    when(users.requireActiveUserId("test1")).thenReturn(2L);
    var refundCase = new Case();
    refundCase.setId(7L);
    refundCase.setUserId(2L);
    refundCase.setCasesStatus("NEED_USER_INFO");
    when(cases.lockByIdAndUserId(7, 2)).thenReturn(refundCase);
    when(cases.findByIdAndUserId(7, 2)).thenReturn(refundCase);
    var interaction = new CaseInteraction();
    interaction.setId(3L);
    interaction.setCaseId(7L);
    interaction.setInteractionType(type);
    interaction.setCaseInteractionsStatus("PENDING");
    when(interactions.findById(7, 3)).thenReturn(interaction);
    return interaction;
  }

  private CaseInteractionAnswerRequest request(String response, Long... evidenceIds) {
    var request = new CaseInteractionAnswerRequest();
    request.setResponse(json.readTree(response));
    request.setEvidenceIds(List.of(evidenceIds));
    return request;
  }

  private void expectError(Runnable action, ErrorCode code) {
    assertThatThrownBy(action::run)
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception -> assertThat(exception.getErrorCode()).isEqualTo(code));
    verify(interactions, never()).answerInteraction(anyLong(), anyLong(), anyLong(), anyString());
    verify(runs, never()).enqueue(anyLong(), anyString(), anyString());
    verify(cases, never()).updateStatus(anyLong(), anyLong(), anyString());
    verifyNoInteractions(histories);
  }

  @Test
  void listsOwnedQuestionsWithStatusAndPagination() {
    var interaction = prepare("TEXT");
    when(interactions.findPage(7, "PENDING", 20, 40)).thenReturn(List.of(interaction));
    when(interactions.count(7, "PENDING")).thenReturn(41L);
    var result = service.list("test1", 7, "PENDING", 2, 20);
    assertThat(result.getItems()).containsExactly(interaction);
    assertThat(result.getTotal()).isEqualTo(41);
  }

  @ParameterizedTest
  @CsvSource({"-1,20,PENDING", "0,0,PENDING", "0,101,PENDING", "0,20,UNKNOWN"})
  void rejectsInvalidListFilters(int page, int size, String status) {
    expectError(() -> service.list("test1", 7, status, page, size), ErrorCode.INVALID_REQUEST);
    verifyNoInteractions(interactions, users);
  }

  @Test
  void rejectsOtherUsersCase() {
    when(users.requireActiveUserId("test1")).thenReturn(2L);
    expectError(() -> service.answer("test1", 7, 3, request("true")), ErrorCode.CASE_NOT_FOUND);
    verifyNoInteractions(interactions, evidences, runs);
  }

  @Test
  void rejectsQuestionOutsideCase() {
    prepare("TEXT");
    when(interactions.findById(7, 3)).thenReturn(null);
    expectError(
        () -> service.answer("test1", 7, 3, request("true")), ErrorCode.CASE_INTERACTION_NOT_FOUND);
  }

  @ParameterizedTest
  @ValueSource(strings = {"TEXT", "SELECT", "FILE_UPLOAD"})
  void answersQuestionAndEnqueuesAnalysis(String type) {
    var interaction = prepare(type);
    interaction.setPrompt("추가 확인 질문");
    when(interactions.findLatestRequirement(7, "requirement:")).thenReturn("기존 요구사항");
    interaction.setOptions("[{\"value\":\"yes\",\"label\":\"Yes\"}]");
    var request = request("\"yes\"");
    if ("FILE_UPLOAD".equals(type)) {
      request = request("\"yes\"", 9L, 9L);
      var evidence = new CaseEvidence();
      evidence.setContentType("image/jpeg");
      evidence.setFilename("receipt.jpg");
      when(evidences.findByCaseIdAndEvidenceId(7, 9)).thenReturn(evidence);
    }
    when(interactions.answerInteraction(eq(7L), eq(3L), eq(2L), anyString())).thenReturn(1);
    when(cases.updateStatus(7, 2, "ANALYZING")).thenReturn(1);
    var run = new OrchestratorRun();
    run.setId(11L);
    when(runs.enqueue(7, "USER_INFO_UPDATED", "interaction:3")).thenReturn(run);
    assertThat(service.answer("test1", 7, 3, request)).isSameAs(run);
    var order = inOrder(interactions, runs, cases, histories);
    order
        .verify(interactions)
        .answerInteraction(
            eq(7L),
            eq(3L),
            eq(2L),
            argThat(
                stored -> {
                  var data = json.readTree(stored);
                  return data.path("response").asString().equals("yes")
                      && data.path("requirement").asString().startsWith("기존 요구사항\n\n")
                      && data.path("requirement").asString().contains("확인 항목: 추가 확인 질문")
                      && data.path("requirement")
                          .asString()
                          .contains("사용자 답변: " + ("SELECT".equals(type) ? "Yes" : "yes"))
                      && data.path("requirement").asString().contains("제출한 증빙: receipt.jpg")
                          == "FILE_UPLOAD".equals(type)
                      && data.path("evidenceIds").size() == ("FILE_UPLOAD".equals(type) ? 1 : 0);
                }));
    order.verify(runs).enqueue(7, "USER_INFO_UPDATED", "interaction:3");
    order.verify(cases).updateStatus(7, 2, "ANALYZING");
    order.verify(histories).insertHistory(eq(7L), eq("ANALYZING"), anyString());
  }

  @ParameterizedTest
  @CsvSource({"TEXT,false", "TEXT,true", "FILE_UPLOAD,false", "FILE_UPLOAD,true"})
  void acceptsTextOrPhotoRegardlessOfQuestionType(String type, boolean photoOnly) {
    prepare(type);
    var answer = photoOnly ? request("\"\"", 9L) : request("\"Delivered November 16\"");
    if (photoOnly) {
      var evidence = new CaseEvidence();
      evidence.setContentType("image/jpeg");
      when(evidences.findByCaseIdAndEvidenceId(7, 9)).thenReturn(evidence);
    }
    when(interactions.answerInteraction(eq(7L), eq(3L), eq(2L), anyString())).thenReturn(1);
    when(cases.updateStatus(7, 2, "ANALYZING")).thenReturn(1);
    var run = new OrchestratorRun();
    when(runs.enqueue(7, "USER_INFO_UPDATED", "interaction:3")).thenReturn(run);
    assertThat(service.answer("test1", 7, 3, answer)).isSameAs(run);
  }

  @Test
  void identicalAnswerReturnsExistingRunWithoutWriting() {
    var interaction = prepare("TEXT");
    interaction.setCaseInteractionsStatus("ANSWERED");
    interaction.setResponse("{\"response\":\"yes\",\"evidenceIds\":[]}");
    var run = new OrchestratorRun();
    when(runs.findByTrigger(7, "USER_INFO_UPDATED", "interaction:3")).thenReturn(run);
    assertThat(service.answer("test1", 7, 3, request("\"yes\""))).isSameAs(run);
    verify(interactions, never()).answerInteraction(anyLong(), anyLong(), anyLong(), anyString());
    verify(runs, never()).enqueue(anyLong(), anyString(), anyString());
    verify(cases, never()).updateStatus(anyLong(), anyLong(), anyString());
    verifyNoInteractions(histories);
  }

  @Test
  void changedAnswerConflictsWithExistingRun() {
    var interaction = prepare("TEXT");
    interaction.setCaseInteractionsStatus("ANSWERED");
    interaction.setResponse("{\"response\":\"yes\",\"evidenceIds\":[]}");
    when(runs.findByTrigger(7, "USER_INFO_UPDATED", "interaction:3"))
        .thenReturn(new OrchestratorRun());
    expectError(
        () -> service.answer("test1", 7, 3, request("\"no\"")),
        ErrorCode.CASE_REQUIREMENT_CONFLICT);
  }

  @ParameterizedTest
  @CsvSource({
    "TEXT,null",
    "TEXT,123",
    "TEXT,'\"   \"'",
    "SELECT,'\"missing\"'",
    "FILE_UPLOAD,true"
  })
  void rejectsInvalidAnswers(String type, String response) {
    var interaction = prepare(type);
    interaction.setOptions("[\"yes\"]");
    expectError(() -> service.answer("test1", 7, 3, request(response)), ErrorCode.INVALID_REQUEST);
  }

  @Test
  void rejectsEvidenceOutsideCase() {
    prepare("FILE_UPLOAD");
    expectError(
        () -> service.answer("test1", 7, 3, request("true", 99L)), ErrorCode.INVALID_REQUEST);
  }

  @ParameterizedTest
  @ValueSource(strings = {"application/pdf", "text/plain", "application/octet-stream"})
  void rejectsNonImageEvidence(String contentType) {
    prepare("FILE_UPLOAD");
    var evidence = new CaseEvidence();
    evidence.setContentType(contentType);
    when(evidences.findByCaseIdAndEvidenceId(7, 9)).thenReturn(evidence);
    expectError(
        () -> service.answer("test1", 7, 3, request("true", 9L)), ErrorCode.INVALID_REQUEST);
    verify(interactions, never()).answerInteraction(anyLong(), anyLong(), anyLong(), anyString());
    verify(runs, never()).enqueue(anyLong(), anyString(), anyString());
  }

  @ParameterizedTest
  @ValueSource(strings = {"CLOSED", "RESOLVED"})
  void rejectsAnswersForFinishedCase(String status) {
    prepare("TEXT");
    cases.lockByIdAndUserId(7, 2).setCasesStatus(status);
    expectError(
        () -> service.answer("test1", 7, 3, request("\"yes\"")),
        ErrorCode.CASE_REQUIREMENT_CONFLICT);
  }
}
