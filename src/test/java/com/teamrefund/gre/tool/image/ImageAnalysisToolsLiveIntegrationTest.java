package com.teamrefund.gre.tool.image;

import static org.junit.jupiter.api.Assertions.*;

import com.teamrefund.gre.ai.orchestrator.AgentStepResult;
import com.teamrefund.gre.ai.orchestrator.CaseContext;
import com.teamrefund.gre.ai.orchestrator.OrchestratorState;
import com.teamrefund.gre.service.cases.CaseEvidenceService;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.support.ToolCallbacks;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import tools.jackson.databind.json.JsonMapper;

/** 실제 DB·AI를 호출하므로 명시적으로 활성화한 경우에만 실행합니다. 생성한 증빙은 종료 시 삭제합니다. */
@SpringBootTest
@EnabledIfEnvironmentVariable(named = "GRE_IMAGE_LIVE_TEST", matches = "true")
class ImageAnalysisToolsLiveIntegrationTest {
  @Autowired ImageAnalysisTools tools;
  @Autowired CaseEvidenceService storage;
  @Autowired JdbcTemplate jdbc;
  @Autowired JsonMapper jsonMapper;

  @Test
  void simulatedOrchestratorCallsRealToolAndReceivesProgressAndFocusedReanalysis()
      throws Exception {
    long caseId = Long.parseLong(System.getenv().getOrDefault("GRE_IMAGE_TEST_CASE_ID", "27"));
    String loginId =
        jdbc.queryForObject(
            "SELECT u.login_id FROM cases c JOIN users u ON u.id=c.user_id WHERE c.id=?",
            String.class,
            caseId);
    var source =
        jdbc.queryForMap(
            "SELECT file_data, content_type FROM case_evidences WHERE case_id=? ORDER BY id LIMIT 1",
            caseId);
    byte[] image = (byte[]) source.get("file_data");
    String filename = "TOOL-LIVE-" + UUID.randomUUID() + ".png";
    var photo = new MockMultipartFile("file", filename, (String) source.get("content_type"), image);
    long evidenceId = storage.save(loginId, caseId, List.of(photo)).getFirst().getId();

    try {
      var caseContext =
          new CaseContext(
              caseId,
              null,
              null,
              null,
              null,
              null,
              null,
              null,
              null,
              List.of(),
              List.of(evidenceId),
              List.of());
      // 관리자 AI가 제공할 실행 상태와 진행 콜백을 테스트에서 대신 구성
      var state = new OrchestratorState(0L, "TEST", caseContext, List.of());
      List<String> notifications = new ArrayList<>();
      List<String> snapshots = new ArrayList<>();
      var steps = new LinkedHashMap<String, AgentStepResult>();
      Consumer<AgentStepResult> progress =
          step -> {
            steps.put(step.getStepId(), step);
            state.setSteps(List.copyOf(steps.values()));
            notifications.add(step.getStatus());
            snapshots.add(jsonMapper.writeValueAsString(state));
          };
      var toolContext =
          new ToolContext(
              Map.of(
                  ImageAnalysisTools.LOGIN_ID,
                  loginId,
                  ImageAnalysisTools.STATE,
                  state,
                  ImageAnalysisTools.PROGRESS,
                  progress));
      var callback = ToolCallbacks.from(tools)[0];

      String output = callback.call("{\"evidenceId\":" + evidenceId + "}", toolContext);
      var initial = jsonMapper.readTree(output);
      assertEquals("COMPLETED", initial.path("status").asString());
      assertEquals(List.of("PROCESSING", "COMPLETED"), notifications);
      assertEquals(
          "PROCESSING",
          jsonMapper.readTree(snapshots.getFirst()).path("steps").get(0).path("status").asString());
      assertEquals(
          initial.path("summary").asString(),
          state.getEvidenceAnalysisResults().getFirst().getSummary());
      assertEquals(
          initial.path("summary").asString(),
          jsonMapper
              .readTree(snapshots.getLast())
              .path("evidenceAnalysisResults")
              .get(0)
              .path("summary")
              .asString());
      var saved =
          jdbc.queryForMap(
              "SELECT description, case_evidences_analysis_status, updated_at, file_data FROM case_evidences WHERE id=?",
              evidenceId);
      assertEquals(initial.path("summary").asString(), saved.get("description"));
      assertEquals("COMPLETED", saved.get("case_evidences_analysis_status"));
      assertArrayEquals(image, (byte[]) saved.get("file_data"));
      System.out.println(
          "LIVE PASS: ToolCallback -> real Service/AI/DB; PROCESSING -> COMPLETED; state snapshot includes saved description");

      notifications.clear();
      snapshots.clear();
      String focusedOutput =
          callback.call(
              jsonMapper.writeValueAsString(
                  Map.of(
                      "evidenceId",
                      evidenceId,
                      "analysisRequest",
                      "写真に表示された注文番号を確認し、韓国語で説明してください。")),
              toolContext);
      var focused = jsonMapper.readTree(focusedOutput);
      assertEquals("COMPLETED", focused.path("status").asString());
      assertFalse(focused.path("summary").asString().isBlank());
      assertEquals(List.of("PROCESSING", "COMPLETED"), notifications);
      assertEquals(1, state.getEvidenceAnalysisResults().size());
      assertEquals(
          focused.path("summary").asString(),
          state.getEvidenceAnalysisResults().getFirst().getSummary());
      var after =
          jdbc.queryForMap(
              "SELECT description, case_evidences_analysis_status, updated_at, file_data FROM case_evidences WHERE id=?",
              evidenceId);
      assertEquals(saved.get("description"), after.get("description"));
      assertEquals(
          saved.get("case_evidences_analysis_status"), after.get("case_evidences_analysis_status"));
      assertEquals(saved.get("updated_at"), after.get("updated_at"));
      assertArrayEquals(image, (byte[]) after.get("file_data"));
      System.out.println(
          "LIVE PASS: focused reanalysis returns new result and progress; initial DB description/status/time/image preserved");
      System.out.println("LIVE focused result: " + focused.path("summary").asString());
    } finally {
      assertEquals(
          1,
          jdbc.update(
              "DELETE FROM case_evidences WHERE id=? AND case_id=? AND filename=?",
              evidenceId,
              caseId,
              filename));
      System.out.println("LIVE cleanup: temporary evidence deleted; existing case/photos retained");
    }
  }
}
