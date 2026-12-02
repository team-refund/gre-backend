package com.teamrefund.gre.service.cases;

import static org.assertj.core.api.Assertions.*;

import com.teamrefund.gre.dao.orchestrator.OrchestratorRunDao;
import com.teamrefund.gre.dto.query.cases.CaseRegistrationResult;
import com.teamrefund.gre.dto.request.cases.CaseRegistrationRequest;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** 실제 이력 페이지 SQL과 Run JSON 조회를 검증합니다. 합성 데이터는 종료 시 롤백합니다. */
@SpringBootTest(properties = "gre.orchestrator.enabled=false")
@Transactional
@EnabledIfEnvironmentVariable(named = "GRE_CASE_RESULT_QUERY_DB_TEST", matches = "true")
class CaseResultQueryIntegrationTest {
  @Autowired private CaseRegistrationService registration;
  @Autowired private CaseRequirementService requirements;
  @Autowired private CaseResultQueryService queries;
  @Autowired private OrchestratorRunDao runs;
  @Autowired private JsonMapper json;

  private CaseRegistrationResult register() {
    var request =
        json.readValue(
            """
        {"caseType":"REFUND_DELAY","merchantName":"[TEST] Result query rollback",
        "merchantEmail":"seller@example.invalid","purchaseSite":"https://www.ebay.com",
        "orderNumber":"RESULT-QUERY-TEST","purchaseDate":"2026-11-10",
        "paymentAmount":129000,"requirement":"조회 API의 합성 테스트 데이터입니다."}
        """,
            CaseRegistrationRequest.class);
    return registration.registerCase("test1", request);
  }

  @Test
  void pagesRegistrationAndAnalyzingHistoriesFromDatabase() {
    var registered = register();
    var first = queries.listHistories("test1", registered.getCaseId(), 0, 1);
    assertThat(first.getTotal()).isEqualTo(2);
    assertThat(first.getItems()).hasSize(1);
    assertThat(first.getItems().getFirst().getCaseTimelineStatus()).isEqualTo("ANALYZING");
    var second = queries.listHistories("test1", registered.getCaseId(), 1, 1);
    assertThat(second.getItems().getFirst().getCaseTimelineStatus()).isEqualTo("REGISTERED");
  }

  @Test
  void readsOnlyRunSnapshotAndDoesNotMixItWithNewPendingRun() {
    var registered = register();
    var caseId = registered.getCaseId();
    runs.claimPending(registered.getRunId());
    var snapshot =
        """
        {"result":{"policyReviewResult":{"caseId":%d,"policyRagResultId":99999,
        "searchStatus":"POLICY_NOT_FOUND","searchNote":"Run 스냅샷 테스트",
        "clauses":[],"reviews":[],"similarityScores":[]}}}
        """
            .formatted(caseId);
    runs.markCompleted(registered.getRunId(), "FINISH_RUN", snapshot);
    var selected = queries.getPolicyReview("test1", caseId, registered.getRunId());
    assertThat(selected.getReview().getPolicyRagResultId()).isEqualTo(99999L);
    var next = requirements.submitRequirementUpdate("test1", caseId, UUID.randomUUID(), "수정한 요구사항");
    var latest = queries.getPolicyReview("test1", caseId, null);
    assertThat(latest.getRun().getId()).isEqualTo(next.getId());
    assertThat(latest.getReview()).isNull();
    assertThat(queries.getPolicyReview("test1", caseId, registered.getRunId()).getReview())
        .isNotNull();
  }
}
