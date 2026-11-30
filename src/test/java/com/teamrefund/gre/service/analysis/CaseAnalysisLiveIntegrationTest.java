package com.teamrefund.gre.service.analysis;

import static org.assertj.core.api.Assertions.assertThat;

import com.teamrefund.gre.ai.analysis.CaseAnalysisRequest;
import com.teamrefund.gre.ai.orchestrator.AgentExecutionContext;
import com.teamrefund.gre.ai.orchestrator.AgentResultStatus;
import com.teamrefund.gre.ai.orchestrator.AgentStepResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import tools.jackson.databind.json.JsonMapper;

/** 명시적으로 활성화했을 때만 실행하는 실제 DB·LLM 통합 검증입니다. */
@SpringBootTest(properties = "gre.orchestrator.enabled=false")
@EnabledIfEnvironmentVariable(named = "GRE_CASE_ANALYSIS_LIVE_TEST", matches = "true")
class CaseAnalysisLiveIntegrationTest {
  @Autowired private CaseAnalysisSourceService sources;
  @Autowired private CaseAnalysisService service;
  @Autowired private JsonMapper jsonMapper;

  @Test
  void summarizesPersistedCaseWithRealModel() throws Exception {
    long caseId = Long.parseLong(System.getenv("GRE_CASE_ANALYSIS_CASE_ID"));
    long runId = Long.parseLong(System.getenv("GRE_CASE_ANALYSIS_RUN_ID"));
    var request =
        new CaseAnalysisRequest(
            new AgentExecutionContext(runId, caseId, "case-analysis-live", null), null);
    var source = sources.load("test1", request);
    assertThat(source.getMessages()).hasSize(3);
    assertThat(source.getEvidences()).hasSize(1);
    assertThat(source.getAnswers()).hasSize(1);
    assertThat(source.getCaseContext().getPaymentAmountKrw()).isEqualTo(129000L);
    var steps = new ArrayList<AgentStepResult>();
    var result = service.analyze("test1", request, steps::add);
    var output = Path.of("build", "case-analysis-live-result.json");
    Files.createDirectories(output.getParent());
    Files.writeString(
        output, jsonMapper.writerWithDefaultPrettyPrinter().writeValueAsString(result));
    assertThat(result.getStatus()).isEqualTo(AgentResultStatus.COMPLETED);
    assertThat(result.getCaseId()).isEqualTo(caseId);
    assertThat(result.getSummary()).containsPattern("[가-힣]");
    assertThat(result.getReviewedMessageIds())
        .isNotEmpty()
        .allMatch(source.getCaseContext().getRelatedMessageIds()::contains);
    assertThat(result.getVerifiedFacts()).isNotEmpty().allMatch(fact -> !fact.isVerified());
    assertThat(result.getUncertainties()).containsAll(source.getLimitations());
    assertThat(steps)
        .extracting(AgentStepResult::getStatus)
        .isEqualTo(List.of("PROCESSING", "COMPLETED"));
  }
}
