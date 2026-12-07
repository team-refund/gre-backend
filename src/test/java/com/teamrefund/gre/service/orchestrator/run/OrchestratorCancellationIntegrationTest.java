package com.teamrefund.gre.service.orchestrator.run;

import static org.assertj.core.api.Assertions.*;

import com.teamrefund.gre.ai.orchestrator.*;
import com.teamrefund.gre.dao.cases.CaseInteractionDao;
import com.teamrefund.gre.dao.orchestrator.OrchestratorRunDao;
import com.teamrefund.gre.dto.request.cases.CaseRegistrationRequest;
import com.teamrefund.gre.entity.cases.CaseInteraction;
import com.teamrefund.gre.exception.OrchestratorRunCancelledException;
import com.teamrefund.gre.service.cases.CaseRegistrationService;
import com.teamrefund.gre.service.cases.CaseRequirementService;
import com.teamrefund.gre.service.orchestrator.policy.OrchestratorPolicyPersistenceService;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** 실제 DB에서 취소 SQL과 늦은 완료 차단을 검증합니다. 합성 데이터는 테스트 종료 시 전부 롤백합니다. */
@SpringBootTest(properties = "gre.orchestrator.enabled=false")
@Transactional
@EnabledIfEnvironmentVariable(named = "GRE_ORCHESTRATOR_CANCELLATION_DB_TEST", matches = "true")
class OrchestratorCancellationIntegrationTest {
  @Autowired private CaseRegistrationService registration;
  @Autowired private CaseRequirementService requirements;
  @Autowired private OrchestratorRunDao runs;
  @Autowired private OrchestratorRunService runService;
  @Autowired private CaseInteractionDao interactions;
  @Autowired private OrchestratorCompletionService completion;
  @Autowired private OrchestratorPolicyPersistenceService policyPersistence;
  @Autowired private JsonMapper json;

  private com.teamrefund.gre.dto.query.cases.CaseRegistrationResult register() {
    var request =
        json.readValue(
            """
        {"caseType":"REFUND_DELAY","merchantName":"[TEST] Run cancellation rollback",
        "merchantEmail":"seller@example.invalid","purchaseSite":"https://www.ebay.com",
        "orderNumber":"CANCELLATION-TEST","purchaseDate":"2026-11-10",
        "paymentAmount":129000,"requirement":"합성 데이터로 취소 동작을 검증합니다."}
        """,
            CaseRegistrationRequest.class);
    return registration.registerCase("test1", request);
  }

  @Test
  void replacingProcessingRunBlocksLateProgressAndQuestionCompletion() {
    var original = register();
    assertThat(runs.claimPending(original.getRunId())).isEqualTo(1);
    var snapshot = "{\"steps\":[]}";
    assertThat(runs.updateProgress(original.getRunId(), snapshot)).isEqualTo(1);
    var key = UUID.randomUUID();
    var replacement =
        requirements.submitRequirementUpdate("test1", original.getCaseId(), key, "변경된 요구사항");
    assertThat(runs.findById(original.getRunId()).getOrchestratorRunsStatus())
        .isEqualTo("CANCELLED");
    assertThat(runs.findById(replacement.getId()).getOrchestratorRunsStatus()).isEqualTo("PENDING");
    assertThat(runs.claimPending(original.getRunId())).isZero();
    assertThat(runs.updateProgress(original.getRunId(), "{}")).isZero();
    assertThat(runs.markFailed(original.getRunId(), "LATE_FAILURE", "{}")).isZero();
    assertThatThrownBy(() -> runService.throwIfCancelled(original.getRunId()))
        .isInstanceOf(OrchestratorRunCancelledException.class);
    assertThatThrownBy(
            () ->
                policyPersistence.save(
                    null,
                    new AgentExecutionContext(
                        original.getRunId(),
                        original.getCaseId(),
                        "policy-review",
                        "orchestrator")))
        .isInstanceOf(OrchestratorRunCancelledException.class);
    var question = new RequiredInformation("late", "늦게 도착한 질문", "TEXT", List.of(), true);
    completion.complete(
        original.getRunId(),
        new OrchestratorEngine.Result("REQUEST_USER_INFO", "{}", List.of(question)),
        List.of());
    assertThat(interactions.findPage(original.getCaseId(), "PENDING", 20, 0)).isEmpty();
    assertThat(runs.findById(original.getRunId()).getResultData()).contains("steps");
    var duplicate =
        requirements.submitRequirementUpdate("test1", original.getCaseId(), key, "변경된 요구사항");
    assertThat(duplicate.getId()).isEqualTo(replacement.getId());
    assertThat(runs.findById(replacement.getId()).getOrchestratorRunsStatus()).isEqualTo("PENDING");
  }

  @Test
  void replacingCompletedRunKeepsItsHistoryAndCancelsItsOutstandingQuestion() {
    var original = register();
    runs.claimPending(original.getRunId());
    runs.markCompleted(original.getRunId(), "REQUEST_USER_INFO", "{}");
    var question = new CaseInteraction();
    question.setCaseId(original.getCaseId());
    question.setRunId(original.getRunId());
    question.setInteractionType("TEXT");
    question.setPrompt("이전 요구사항에 대한 질문");
    question.setOptions("[]");
    assertThat(interactions.insertInteraction(question)).isEqualTo(1);
    requirements.submitRequirementUpdate(
        "test1", original.getCaseId(), UUID.randomUUID(), "새로운 요구사항");
    assertThat(runs.findById(original.getRunId()).getOrchestratorRunsStatus())
        .isEqualTo("COMPLETED");
    assertThat(interactions.findPage(original.getCaseId(), "PENDING", 20, 0)).isEmpty();
    assertThat(interactions.findPage(original.getCaseId(), "CANCELLED", 20, 0)).hasSize(1);
  }
}
