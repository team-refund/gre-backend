package com.teamrefund.gre.service.review;

import static org.assertj.core.api.Assertions.assertThat;

import com.teamrefund.gre.ai.orchestrator.AgentExecutionContext;
import com.teamrefund.gre.ai.review.CaseReviewModel;
import com.teamrefund.gre.ai.review.CaseReviewRequest;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import tools.jackson.databind.json.JsonMapper;

/** 명시적으로 활성화한 경우에만 사진 없는 합성 사건의 실제 모델 출력을 검증합니다. DB는 변경하지 않습니다. */
@SpringBootTest(properties = "gre.orchestrator.enabled=false")
@EnabledIfEnvironmentVariable(named = "GRE_CASE_REVIEW_NO_PHOTO_LIVE_TEST", matches = "true")
class CaseReviewNoPhotoLiveIntegrationTest {
  @Autowired private CaseReviewSourceService sources;
  @Autowired private CaseReviewModel model;
  @Autowired private CaseReviewValidationService validation;
  @Autowired private JsonMapper json;

  @Test
  void reviewsNoPhotoCaseWithRealModel() throws Exception {
    long caseId = Long.parseLong(System.getenv("GRE_CASE_REVIEW_CASE_ID"));
    long runId = Long.parseLong(System.getenv("GRE_CASE_REVIEW_RUN_ID"));
    var source =
        sources.load(
            "test1",
            new CaseReviewRequest(
                new AgentExecutionContext(runId, caseId, "case-review", "orchestrator"), null));
    assertThat(source.getEvidences()).isEmpty();
    var result = model.review(source);
    var output = Path.of("build", "case-review-no-photo-live-result.json");
    Files.createDirectories(output.getParent());
    Files.writeString(output, json.writerWithDefaultPrettyPrinter().writeValueAsString(result));
    validation.validateResult(source, result);
  }
}
