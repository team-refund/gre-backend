package com.teamrefund.gre.service.cases;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.teamrefund.gre.dao.cases.CaseDao;
import com.teamrefund.gre.dao.cases.CaseStatusHistoryDao;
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
import tools.jackson.databind.json.JsonMapper;

class CaseResultQueryServiceTest {
  private final ActiveUserService users = mock(ActiveUserService.class);
  private final CaseDao cases = mock(CaseDao.class);
  private final CaseStatusHistoryDao histories = mock(CaseStatusHistoryDao.class);
  private final OrchestratorRunDao runs = mock(OrchestratorRunDao.class);
  private final CaseResultQueryService service =
      new CaseResultQueryService(users, cases, histories, runs, JsonMapper.builder().build());

  @BeforeEach
  void prepare() {
    when(users.requireActiveUserId("test1")).thenReturn(5L);
    var refundCase = new Case();
    refundCase.setId(14L);
    refundCase.setUserId(5L);
    when(cases.findByIdAndUserId(14, 5)).thenReturn(refundCase);
  }

  private OrchestratorRun run(String status) {
    var run = new OrchestratorRun();
    run.setId(19L);
    run.setCaseId(14L);
    run.setOrchestratorRunsStatus(status);
    run.setResultData(
        """
        {"result":{"policyReviewResult":{"caseId":14,"policyRagResultId":17,
        "searchStatus":"EVIDENCE_SUFFICIENT","searchNote":"저장된 검토 결과",
        "clauses":[],"reviews":[],"similarityScores":[]}}}
        """);
    return run;
  }

  @Test
  void pagesHistoriesWithOwnedCaseAndLongOffset() {
    when(histories.findPageByCaseIdAndUserId(14, 5, 20, 40L)).thenReturn(List.of());
    when(histories.countByCaseIdAndUserId(14, 5)).thenReturn(45L);
    assertThat(service.listHistories("test1", 14, 2, 20).getTotal()).isEqualTo(45);
    verify(histories).findPageByCaseIdAndUserId(14, 5, 20, 40L);
  }

  @Test
  void rejectsInvalidPageBeforeQuery() {
    assertThatThrownBy(() -> service.listHistories("test1", 14, -1, 20))
        .isInstanceOf(BusinessException.class);
    assertThatThrownBy(() -> service.listHistories("test1", 14, 0, 101))
        .isInstanceOf(BusinessException.class);
    verifyNoInteractions(histories);
  }

  @Test
  void deniesOtherUsersCaseBeforeReadingRunsOrHistory() {
    when(cases.findByIdAndUserId(14, 5)).thenReturn(null);
    assertThatThrownBy(() -> service.getPolicyReview("test1", 14, null))
        .isInstanceOf(BusinessException.class);
    assertThatThrownBy(() -> service.listHistories("test1", 14, 0, 20))
        .isInstanceOf(BusinessException.class);
    verifyNoInteractions(runs, histories);
  }

  @Test
  void readsPolicyOnlyFromSelectedRunSnapshot() {
    when(runs.findOwnedById(19, "test1")).thenReturn(run("COMPLETED"));
    var result = service.getPolicyReview("test1", 14, 19L);
    assertThat(result.getReview().getPolicyRagResultId()).isEqualTo(17);
    assertThat(result.getReview().getSearchNote()).isEqualTo("저장된 검토 결과");
    verify(runs, never()).findLatestByCaseId(anyLong());
  }

  @ParameterizedTest
  @ValueSource(strings = {"PENDING", "PROCESSING", "CANCELLED", "FAILED"})
  void doesNotSubstituteOlderPolicyWhenLatestRunHasNoCompletedResult(String status) {
    when(runs.findLatestByCaseId(14)).thenReturn(run(status));
    var result = service.getPolicyReview("test1", 14, null);
    assertThat(result.getRun().getOrchestratorRunsStatus()).isEqualTo(status);
    assertThat(result.getReview()).isNull();
  }

  @Test
  void returnsEmptyResultForCaseWithoutRunsOrPolicyReview() {
    assertThat(service.getPolicyReview("test1", 14, null).getRun()).isNull();
    var run = run("COMPLETED");
    run.setResultData("{\"result\":{\"decision\":{}}}");
    when(runs.findLatestByCaseId(14)).thenReturn(run);
    assertThat(service.getPolicyReview("test1", 14, null).getReview()).isNull();
  }

  @Test
  void rejectsRunFromAnotherCaseEvenWhenOwnedBySameUser() {
    var run = run("COMPLETED");
    run.setCaseId(15L);
    when(runs.findOwnedById(19, "test1")).thenReturn(run);
    assertThatThrownBy(() -> service.getPolicyReview("test1", 14, 19L))
        .isInstanceOfSatisfying(
            BusinessException.class,
            error ->
                assertThat(error.getErrorCode()).isEqualTo(ErrorCode.ORCHESTRATOR_RUN_NOT_FOUND));
  }

  @Test
  void rejectsStoredPolicyReferencingAnotherCase() {
    var run = run("COMPLETED");
    run.setResultData(run.getResultData().replace("\"caseId\":14", "\"caseId\":99"));
    when(runs.findLatestByCaseId(14)).thenReturn(run);
    assertThatThrownBy(() -> service.getPolicyReview("test1", 14, null))
        .isInstanceOf(IllegalStateException.class);
  }
}
