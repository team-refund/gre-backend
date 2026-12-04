package com.teamrefund.gre.controller.cases;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.teamrefund.gre.ai.policy.*;
import com.teamrefund.gre.dto.query.cases.*;
import com.teamrefund.gre.entity.cases.CaseStatusHistory;
import com.teamrefund.gre.entity.orchestrator.OrchestratorRun;
import com.teamrefund.gre.exception.*;
import com.teamrefund.gre.service.cases.*;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.json.JsonMapper;

class CaseResultQueryControllerTest {
  private final CaseResultQueryService queries = mock(CaseResultQueryService.class);
  private final CaseRegistrationService registration = mock(CaseRegistrationService.class);
  private final CaseDeletionService deletion = mock(CaseDeletionService.class);
  private MockMvc mvc;

  @BeforeEach
  void prepare() {
    var controller =
        new CaseController(
            mock(CaseService.class),
            mock(CaseInteractionService.class),
            JsonMapper.builder().build(),
            registration,
            mock(CaseRequirementService.class),
            queries,
            mock(CaseEvidenceService.class),
            1024L,
            mock(CaseLifecycleService.class),
            deletion,
            mock(CaseReplySyncService.class));
    mvc =
        MockMvcBuilders.standaloneSetup(controller)
            .setControllerAdvice(new GlobalExceptionHandler())
            .build();
  }

  @Test
  void rejectsInvalidHistoryPaginationBeforeCallingService() throws Exception {
    for (var request :
        List.of(
            get("/api/cases/14/histories").param("page", "-1"),
            get("/api/cases/14/histories").param("size", "101"))) {
      mvc.perform(request.principal(() -> "test1"))
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }
    verifyNoInteractions(queries);
  }

  @Test
  void rejectsUnsupportedOrOversizedEvidenceUploads() throws Exception {
    var text = new MockMultipartFile("file", "a.txt", "text/plain", new byte[] {1});
    var large = new MockMultipartFile("file", "a.png", "image/png", new byte[1025]);
    for (var file : List.of(text, large)) {
      mvc.perform(multipart("/api/cases/14/evidences").file(file).principal(() -> "test1"))
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }
  }

  @Test
  void rejectsInvalidCaseIdBeforeCallingDeletionService() throws Exception {
    mvc.perform(delete("/api/cases/0").principal(() -> "test1"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    verifyNoInteractions(deletion);
  }

  @Test
  void rejectsInvalidCaseInteractionFilters() throws Exception {
    mvc.perform(
            get("/api/cases/14/interactions")
                .principal(() -> "test1")
                .param("page", "-1")
                .param("status", "UNKNOWN"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
  }

  @Test
  void deletesCaseForAuthenticatedUser() throws Exception {
    mvc.perform(delete("/api/cases/14").principal(() -> "test1")).andExpect(status().isNoContent());
    verify(deletion).deleteCase("test1", 14L);
  }

  @Test
  void acceptsCaseJsonAndRepeatedPhotoPartsInOneRequest() throws Exception {
    var payload =
        new MockMultipartFile(
            "case",
            "case.json",
            "application/json",
            """
            {"caseType":"REFUND_DELAY","merchantName":"Seller","merchantEmail":"seller@example.com",
            "purchaseSite":"https://www.ebay.com","orderNumber":"ORDER-1","purchaseDate":"2026-11-10",
            "paymentAmount":129000,"requirement":"Review the refund"}
            """
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
    var first = new MockMultipartFile("files", "first.png", "image/png", new byte[] {1});
    var second = new MockMultipartFile("files", "second.jpg", "image/jpeg", new byte[] {2});
    when(registration.registerCase(eq("test1"), any(), eq(List.of(first, second))))
        .thenReturn(new CaseRegistrationResult(14L, 24L));

    mvc.perform(
            multipart("/api/cases").file(payload).file(first).file(second).principal(() -> "test1"))
        .andExpect(status().isAccepted())
        .andExpect(jsonPath("$.caseId").value(14))
        .andExpect(jsonPath("$.runId").value(24));
  }

  @Test
  void returnsPagedHistoryWithScreenFieldNames() throws Exception {
    var history = new CaseStatusHistory();
    history.setId(1L);
    history.setCaseId(14L);
    history.setCaseTimelineStatus("ANALYZING");
    history.setDescription("분석을 요청했습니다.");
    history.setCreatedAt(Instant.parse("2026-12-01T00:00:00Z"));
    when(queries.listHistories("test1", 14, 0, 20))
        .thenReturn(new CaseHistoryPageResult(List.of(history), 1));
    mvc.perform(get("/api/cases/14/histories").principal(() -> "test1"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.page").value(0))
        .andExpect(jsonPath("$.total").value(1))
        .andExpect(jsonPath("$.items[0].status").value("ANALYZING"));
  }

  @Test
  void combinesPolicyClauseAndReviewByChunkIdFromSpecifiedRun() throws Exception {
    var run = new OrchestratorRun();
    run.setId(19L);
    run.setOrchestratorRunsStatus("COMPLETED");
    var policy =
        new PolicyReviewResult(
            14L,
            17L,
            PolicySearchStatus.EVIDENCE_SUFFICIENT,
            "정책 근거가 있습니다.",
            List.of(new PolicyClause("a", "Policy", "Original", "https://www.ebay.com/help")),
            List.of(
                new ClauseReview("unrelated", PolicyApplicability.NOT_APPLICABLE, "Other", null),
                new ClauseReview("a", PolicyApplicability.UNCERTAIN, "추가 확인이 필요합니다.", "반품 수령일")),
            null,
            List.of());
    when(queries.getPolicyReview("test1", 14, 19L))
        .thenReturn(new CasePolicyReviewResult(run, policy));
    mvc.perform(get("/api/cases/14/policy-evidences").param("runId", "19").principal(() -> "test1"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.runId").value(19))
        .andExpect(jsonPath("$.searchStatus").value("EVIDENCE_SUFFICIENT"))
        .andExpect(jsonPath("$.items[0].applicability").value("UNCERTAIN"))
        .andExpect(jsonPath("$.items[0].missingInformation").value("반품 수령일"));
  }

  @Test
  void returnsEmptyItemsWithRunStatusWhileProcessing() throws Exception {
    var run = new OrchestratorRun();
    run.setId(24L);
    run.setOrchestratorRunsStatus("PROCESSING");
    when(queries.getPolicyReview("test1", 14, null))
        .thenReturn(new CasePolicyReviewResult(run, null));
    mvc.perform(get("/api/cases/14/policy-evidences").principal(() -> "test1"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.runStatus").value("PROCESSING"))
        .andExpect(jsonPath("$.items").isEmpty());
  }

  @Test
  void preservesOwnershipErrorContract() throws Exception {
    when(queries.getPolicyReview(eq("other"), eq(14L), any()))
        .thenThrow(new BusinessException(ErrorCode.CASE_NOT_FOUND));
    mvc.perform(get("/api/cases/14/policy-evidences").principal(() -> "other"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("CASE_NOT_FOUND"));
  }
}
