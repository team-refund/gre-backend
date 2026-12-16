package com.teamrefund.gre.service.image;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.teamrefund.gre.ai.analysis.EvidenceAnalysisRequest;
import com.teamrefund.gre.ai.analysis.EvidenceAnalysisResult;
import com.teamrefund.gre.ai.image.ImageAnalysisAgent;
import com.teamrefund.gre.ai.orchestrator.AgentExecutionContext;
import com.teamrefund.gre.ai.orchestrator.AgentResultStatus;
import com.teamrefund.gre.ai.orchestrator.CaseContext;
import com.teamrefund.gre.dao.cases.CaseEvidenceDao;
import com.teamrefund.gre.dao.orchestrator.OrchestratorRunDao;
import com.teamrefund.gre.entity.cases.CaseEvidence;
import com.teamrefund.gre.entity.orchestrator.OrchestratorRun;
import com.teamrefund.gre.exception.AgentException;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.exception.ErrorCode;
import com.teamrefund.gre.exception.OrchestratorRunCancelledException;
import com.teamrefund.gre.service.cases.CaseService;
import java.sql.Connection;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionSynchronizationManager;

class ImageAnalysisServiceTest {
  private final CaseService cases = mock(CaseService.class);
  private final CaseEvidenceDao evidences = mock(CaseEvidenceDao.class);
  private final OrchestratorRunDao runs = mock(OrchestratorRunDao.class);
  private final ImageAnalysisAgent agent = mock(ImageAnalysisAgent.class);
  private final CaseEvidence evidence = new CaseEvidence();
  private AnnotationConfigApplicationContext context;
  private ImageAnalysisService service;
  private PlatformTransactionManager transactions;

  @BeforeEach
  void setUp() throws Exception {
    DataSource dataSource = mock(DataSource.class);
    when(dataSource.getConnection())
        .thenAnswer(
            invocation -> {
              Connection connection = mock(Connection.class);
              when(connection.getAutoCommit()).thenReturn(true);
              return connection;
            });
    transactions = new DataSourceTransactionManager(dataSource);
    context = new AnnotationConfigApplicationContext();
    context.register(Config.class);
    context.registerBean(PlatformTransactionManager.class, () -> transactions);
    context.registerBean(
        ImageAnalysisService.class,
        () -> new ImageAnalysisService(cases, evidences, runs, agent, transactions));
    context.refresh();
    service = context.getBean(ImageAnalysisService.class);
    when(runs.lockById(10))
        .thenAnswer(
            invocation -> {
              assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
              return runWithStatus("PROCESSING");
            });
    evidence.setFileData(new byte[] {1, 2, 3});
    evidence.setContentType("image/png");
    when(cases.getEvidence("user", 1, 2)).thenReturn(evidence);
    when(evidences.startAnalysis(anyLong(), anyLong(), eq("PROCESSING")))
        .thenAnswer(
            invocation -> {
              assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
              return 1;
            });
    when(agent.analyze(evidence.getFileData(), "image/png"))
        .thenAnswer(
            invocation -> {
              assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
              return "사진 분석 결과";
            });
    when(evidences.completeAnalysis(1, 2, "사진 분석 결과", "COMPLETED")).thenReturn(1);
    when(evidences.findDescription(anyLong(), anyLong()))
        .thenAnswer(invocation -> evidence.getDescription());
    when(evidences.completeReanalysis(anyLong(), anyLong(), eq("COMPLETED"))).thenReturn(1);
  }

  @AfterEach
  void close() {
    context.close();
  }

  @Test
  void doesNotClaimPhotoWhenRunWasCancelledBeforeClaiming() {
    doReturn(runWithStatus("CANCELLED")).when(runs).lockById(10);

    assertThrows(OrchestratorRunCancelledException.class, () -> analyze("user", 1, 2));

    verifyNoInteractions(evidences, agent);
  }

  @Test
  void releasesPhotoForRetryWhenRunWasCancelledBeforeSaving() {
    doReturn(runWithStatus("PROCESSING"), runWithStatus("CANCELLED")).when(runs).lockById(10);

    assertThrows(OrchestratorRunCancelledException.class, () -> analyze("user", 1, 2));

    verify(evidences).failAnalysis(1, 2, "PENDING");
    verify(evidences, never()).completeAnalysis(anyLong(), anyLong(), anyString(), anyString());
  }

  @Test
  void analyzesStandalonePhotoWithoutLockingARun() {
    var request = request(1, List.of(2L));
    request.getExecutionContext().setRunId(null);

    assertEquals(
        AgentResultStatus.COMPLETED, service.analyze("user", request).getFirst().getStatus());

    verifyNoInteractions(runs);
  }

  private OrchestratorRun runWithStatus(String status) {
    var run = new OrchestratorRun();
    run.setOrchestratorRunsStatus(status);
    return run;
  }

  @Test
  void savesFirstDescriptionWithAiCallOutsideTransaction() {
    var result = analyze("user", 1, 2);
    assertEquals(AgentResultStatus.COMPLETED, result.getStatus());
    assertEquals("사진 분석 결과", result.getSummary());
    var order = inOrder(runs, evidences, agent);
    order.verify(runs).lockById(10);
    order.verify(evidences).startAnalysis(1, 2, "PROCESSING");
    order.verify(agent).analyze(evidence.getFileData(), "image/png");
    order.verify(evidences).completeAnalysis(1, 2, "사진 분석 결과", "COMPLETED");
    verify(evidences, never()).failAnalysis(anyLong(), anyLong(), anyString());
  }

  @Test
  void reanalysisChangesStatusButPreservesOriginalDescription() {
    evidence.setDescription("최초 설명");
    var result = analyze("user", 1, 2);
    assertEquals(AgentResultStatus.COMPLETED, result.getStatus());
    assertEquals("사진 분석 결과", result.getSummary());
    assertEquals("최초 설명", evidence.getDescription());
    var order = inOrder(evidences, agent);
    order.verify(evidences).startAnalysis(1, 2, "PROCESSING");
    order.verify(agent).analyze(evidence.getFileData(), "image/png");
    order.verify(evidences).completeReanalysis(1, 2, "COMPLETED");
    verify(evidences, never()).completeAnalysis(anyLong(), anyLong(), anyString(), anyString());
  }

  @Test
  void failedAiCallMarksFirstAnalysisFailedAndHidesExceptionDetails() {
    when(agent.analyze(any(), any())).thenThrow(new IllegalStateException("private error"));
    var result = analyze("user", 1, 2);
    assertEquals(AgentResultStatus.FAILED, result.getStatus());
    assertEquals("EVIDENCE_ANALYSIS_FAILED", result.getSafeErrorCode());
    assertFalse(result.getSummary().contains("private error"));
    verify(evidences).failAnalysis(1, 2, "FAILED");
    verify(evidences, never()).completeAnalysis(anyLong(), anyLong(), anyString(), anyString());
  }

  @Test
  void emptyAiResultIsNotSaved() {
    when(agent.analyze(any(), any())).thenReturn(" ");
    assertEquals(AgentResultStatus.FAILED, analyze("user", 1, 2).getStatus());
    verify(evidences).failAnalysis(1, 2, "FAILED");
    verify(evidences, never()).completeAnalysis(anyLong(), anyLong(), anyString(), anyString());
  }

  @Test
  void failedReanalysisMarksFailedButPreservesOriginalDescription() {
    evidence.setDescription("최초 설명");
    when(agent.analyze(any(), any())).thenThrow(new IllegalStateException());
    assertEquals(AgentResultStatus.FAILED, analyze("user", 1, 2).getStatus());
    verify(evidences).startAnalysis(1, 2, "PROCESSING");
    verify(evidences).failAnalysis(1, 2, "FAILED");
    verify(evidences, never()).completeAnalysis(anyLong(), anyLong(), anyString(), anyString());
    assertEquals("최초 설명", evidence.getDescription());
  }

  @Test
  void cannotStartSameInitialAnalysisTwice() {
    doReturn(0).when(evidences).startAnalysis(1, 2, "PROCESSING");
    assertEquals("EVIDENCE_ANALYSIS_NOT_STARTED", analyze("user", 1, 2).getSafeErrorCode());
    verifyNoInteractions(agent);
  }

  @Test
  void rejectsUnownedEvidenceBeforeAnalysis() {
    when(cases.getEvidence("user", 1, 2))
        .thenThrow(new BusinessException(ErrorCode.CASE_NOT_FOUND));
    assertThrows(BusinessException.class, () -> analyze("user", 1, 2));
    verifyNoInteractions(evidences, agent);
  }

  private EvidenceAnalysisRequest request(long caseId, List<Long> ids) {
    var context =
        new CaseContext(
            caseId, null, null, null, null, null, null, null, null, List.of(), ids, List.of());
    return new EvidenceAnalysisRequest(
        new AgentExecutionContext(10L, caseId, "image-analysis", "orchestrator"), context, ids);
  }

  private EvidenceAnalysisResult analyze(String loginId, long caseId, long evidenceId) {
    return service.analyze(loginId, request(caseId, List.of(evidenceId))).getFirst();
  }

  @Test
  void preservesDescriptionSavedAfterInitialRead() {
    when(evidences.findDescription(1, 2)).thenReturn("다른 요청이 저장한 최초 설명");

    assertEquals(AgentResultStatus.COMPLETED, analyze("user", 1, 2).getStatus());

    verify(evidences).completeReanalysis(1, 2, "COMPLETED");
    verify(evidences, never()).completeAnalysis(anyLong(), anyLong(), anyString(), anyString());
  }

  @Test
  void analyzesDifferentPhotosConcurrentlyEvenWhenTheyPreviouslySharedALock() throws Exception {
    when(cases.getEvidence("user", 1, 66)).thenReturn(evidence);
    when(evidences.completeAnalysis(1, 66, "사진 분석 결과", "COMPLETED")).thenReturn(1);
    var modelCalls = new CountDownLatch(2);
    when(agent.analyze(evidence.getFileData(), "image/png"))
        .thenAnswer(
            invocation -> {
              modelCalls.countDown();
              assertTrue(modelCalls.await(5, TimeUnit.SECONDS));
              return "사진 분석 결과";
            });

    try (var executor = Executors.newFixedThreadPool(2)) {
      var first = executor.submit(() -> analyze("user", 1, 2));
      var second = executor.submit(() -> analyze("user", 1, 66));
      assertEquals(AgentResultStatus.COMPLETED, first.get(10, TimeUnit.SECONDS).getStatus());
      assertEquals(AgentResultStatus.COMPLETED, second.get(10, TimeUnit.SECONDS).getStatus());
    }
  }

  @Test
  void tenOverlappingRequestsClaimFourDifferentPhotos() throws Exception {
    var photoIds = List.of(2L, 66L, 130L, 194L, 2L, 66L, 130L, 194L, 2L, 66L);
    var claimed = ConcurrentHashMap.<Long>newKeySet();
    var claimAttempts = new CountDownLatch(photoIds.size());
    when(cases.getEvidence("user", 1, 66)).thenReturn(evidence);
    when(cases.getEvidence("user", 1, 130)).thenReturn(evidence);
    when(cases.getEvidence("user", 1, 194)).thenReturn(evidence);
    when(evidences.startAnalysis(eq(1L), anyLong(), eq("PROCESSING")))
        .thenAnswer(
            invocation -> {
              boolean acquired = claimed.add(invocation.getArgument(1));
              claimAttempts.countDown();
              return acquired ? 1 : 0;
            });
    when(evidences.completeAnalysis(eq(1L), anyLong(), eq("사진 분석 결과"), eq("COMPLETED")))
        .thenReturn(1);
    when(agent.analyze(evidence.getFileData(), "image/png"))
        .thenAnswer(
            invocation -> {
              assertTrue(claimAttempts.await(5, TimeUnit.SECONDS));
              return "사진 분석 결과";
            });

    try (var executor = Executors.newFixedThreadPool(photoIds.size())) {
      var requests =
          photoIds.stream().map(id -> executor.submit(() -> analyze("user", 1, id))).toList();
      int completed = 0;
      int rejected = 0;
      for (var request : requests) {
        var result = request.get(10, TimeUnit.SECONDS);
        if (result.getStatus() == AgentResultStatus.COMPLETED) {
          completed++;
        } else {
          assertEquals("EVIDENCE_ANALYSIS_NOT_STARTED", result.getSafeErrorCode());
          rejected++;
        }
      }
      assertEquals(4, completed);
      assertEquals(6, rejected);
    }
    verify(agent, times(4)).analyze(evidence.getFileData(), "image/png");
  }

  @Test
  void handlesMultipleEvidenceIdsInRequestOrder() {
    evidence.setDescription("original");
    when(cases.getEvidence("user", 1, 3)).thenReturn(evidence);
    var results = service.analyze("user", request(1, List.of(2L, 3L)));
    assertEquals(
        List.of(2L, 3L), results.stream().map(EvidenceAnalysisResult::getEvidenceId).toList());
    verify(agent, times(2)).analyze(evidence.getFileData(), "image/png");
    verify(evidences).startAnalysis(1, 2, "PROCESSING");
    verify(evidences).startAnalysis(1, 3, "PROCESSING");
    verify(evidences).completeReanalysis(1, 2, "COMPLETED");
    verify(evidences).completeReanalysis(1, 3, "COMPLETED");
  }

  @Test
  void cancellationAfterFirstPhotoPreventsReadingTheNextPhoto() {
    var cancellation = new IllegalStateException("cancelled");
    var firstPhotoCompleted = new AtomicBoolean();
    assertSame(
        cancellation,
        assertThrows(
            IllegalStateException.class,
            () ->
                service.analyze(
                    "user",
                    request(1, List.of(2L, 3L)),
                    () -> {
                      if (firstPhotoCompleted.get()) {
                        throw cancellation;
                      }
                    },
                    step -> {
                      if ("COMPLETED".equals(step.getStatus())) {
                        firstPhotoCompleted.set(true);
                      }
                    })));
    verify(cases, never()).getEvidence("user", 1, 3);
  }

  @Test
  void rejectsMismatchedCaseContextsBeforeReadingEvidence() {
    var request = request(1, List.of(2L));
    request.getCaseContext().setCaseId(9L);
    var failure = assertThrows(AgentException.class, () -> service.analyze("user", request));
    assertEquals("INVALID_REQUEST", failure.getSafeErrorCode());
    assertEquals("caseContext.caseId", failure.getField());
    assertEquals("CASE_MISMATCH", failure.getReason());
    verifyNoInteractions(cases, evidences, agent);
  }

  @Test
  void rejectsEvidenceOutsideRunScopeBeforeAnalyzingAnyPhoto() {
    var request = request(1, List.of(2L));
    request.setEvidenceIds(List.of(2L, 3L));

    var failure = assertThrows(BusinessException.class, () -> service.analyze("user", request));

    assertEquals(ErrorCode.FORBIDDEN, failure.getErrorCode());
    verifyNoInteractions(cases, evidences, agent);
  }

  @Test
  void unsupportedContentTypeStopsBeforeImageAnalysisOrStatusWrite() {
    evidence.setContentType("application/pdf");

    var result = analyze("user", 1, 2);

    assertEquals(AgentResultStatus.FAILED, result.getStatus());
    assertEquals("INVALID_IMAGE_FORMAT", result.getSafeErrorCode());
    verifyNoInteractions(evidences, agent);
  }

  @Configuration
  @EnableTransactionManagement
  static class Config {}
}
