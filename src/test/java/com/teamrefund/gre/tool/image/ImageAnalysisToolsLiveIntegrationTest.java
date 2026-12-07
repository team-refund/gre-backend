package com.teamrefund.gre.tool.image;

import static org.junit.jupiter.api.Assertions.*;

import com.teamrefund.gre.ai.analysis.EvidenceAnalysisResult;
import com.teamrefund.gre.ai.orchestrator.AgentResultStatus;
import com.teamrefund.gre.ai.orchestrator.CaseContext;
import com.teamrefund.gre.ai.orchestrator.OrchestratorState;
import com.teamrefund.gre.ai.orchestrator.OrchestratorToolContext;
import com.teamrefund.gre.service.cases.CaseEvidenceService;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.ai.support.ToolCallbacks;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** 실제 DB·AI를 호출하므로 명시적으로 활성화한 경우에만 실행합니다. 생성한 증빙은 종료 시 삭제합니다. */
@SpringBootTest
@EnabledIfEnvironmentVariable(named = "GRE_IMAGE_LIVE_TEST", matches = "true")
class ImageAnalysisToolsLiveIntegrationTest {
  @Autowired ImageAnalysisTools tools;
  @Autowired CaseEvidenceService storage;
  @Autowired JdbcTemplate jdbc;
  @Autowired JsonMapper jsonMapper;

  // 기존 증빙을 실제로 분석하는 검증은 별도 환경변수까지 설정한 경우에만 실행
  @Test
  @EnabledIfEnvironmentVariable(named = "GRE_IMAGE_EXISTING_TEST", matches = "true")
  void analyzesExistingCaseEvidenceAndPreservesInitialDescriptions() throws Exception {
    long caseId = Long.parseLong(System.getenv().getOrDefault("GRE_IMAGE_TEST_CASE_ID", "27"));
    String loginId =
        jdbc.queryForObject(
            "SELECT u.login_id FROM cases c JOIN users u ON u.id=c.user_id WHERE c.id=?",
            String.class,
            caseId);
    var before =
        jdbc.queryForList(
            "SELECT id, description, file_data, updated_at FROM case_evidences WHERE case_id=? ORDER BY id",
            caseId);
    assertFalse(before.isEmpty(), "No evidence in requested case");
    List<Long> ids = before.stream().map(row -> ((Number) row.get("id")).longValue()).toList();
    var caseContext =
        new CaseContext(
            caseId, null, null, null, null, null, null, null, null, List.of(), ids, List.of());
    var state = new OrchestratorState(0L, "TEST", caseContext, List.of());
    var context =
        new OrchestratorToolContext(loginId, state, null, null, null, null).toToolContext();
    var callback = ToolCallbacks.from(tools)[0];
    String input = jsonMapper.writeValueAsString(Map.of("request", Map.of("evidenceIds", ids)));
    var processing = new HashSet<Long>();
    String output;
    try (var executor = Executors.newSingleThreadExecutor()) {
      var future = CompletableFuture.supplyAsync(() -> callback.call(input, context), executor);
      long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(180);
      while (true) {
        try {
          output = future.get(200, TimeUnit.MILLISECONDS);
          break;
        } catch (TimeoutException exception) {
          processing.addAll(
              jdbc.queryForList(
                  "SELECT id FROM case_evidences WHERE case_id=? AND case_evidences_analysis_status='PROCESSING'",
                  Long.class,
                  caseId));
          if (System.nanoTime() > deadline) throw exception;
        }
      }
    }
    List<EvidenceAnalysisResult> results =
        jsonMapper.readValue(output, new TypeReference<List<EvidenceAnalysisResult>>() {});
    assertEquals(ids, results.stream().map(EvidenceAnalysisResult::getEvidenceId).toList());
    assertEquals(results, state.getEvidenceAnalysisResults());
    assertTrue(processing.containsAll(ids), "Each evidence must enter PROCESSING during AI call");
    for (int index = 0; index < results.size(); index++) {
      var result = results.get(index);
      assertEquals(caseId, result.getCaseId());
      assertEquals(AgentResultStatus.COMPLETED, result.getStatus());
      assertFalse(result.getSummary().isBlank());
      var after =
          jdbc.queryForMap(
              "SELECT description, file_data, case_evidences_analysis_status, updated_at FROM case_evidences WHERE id=?",
              result.getEvidenceId());
      String previousDescription = (String) before.get(index).get("description");
      assertEquals(
          previousDescription == null || previousDescription.isBlank()
              ? result.getSummary()
              : previousDescription,
          after.get("description"));
      assertEquals("COMPLETED", after.get("case_evidences_analysis_status"));
      assertArrayEquals(
          (byte[]) before.get(index).get("file_data"), (byte[]) after.get("file_data"));
      assertNotEquals(before.get(index).get("updated_at"), after.get("updated_at"));
      System.out.println(
          "EXISTING PASS case="
              + caseId
              + " evidence="
              + result.getEvidenceId()
              + " PROCESSING observed -> COMPLETED; initial description/image preserved; summary="
              + result.getSummary());
    }
    System.out.println("EXISTING ALL PASS count=" + results.size());
  }

  @Test
  void simulatedOrchestratorCallsRealToolAndReusesResultWithinRun() throws Exception {
    long caseId = Long.parseLong(System.getenv().getOrDefault("GRE_IMAGE_TEST_CASE_ID", "27"));
    String loginId =
        jdbc.queryForObject(
            "SELECT u.login_id FROM cases c JOIN users u ON u.id=c.user_id WHERE c.id=?",
            String.class,
            caseId);
    var pixels = new BufferedImage(128, 128, BufferedImage.TYPE_INT_RGB);
    var graphics = pixels.createGraphics();
    try {
      graphics.setColor(java.awt.Color.WHITE);
      graphics.fillRect(0, 0, 128, 128);
      graphics.setColor(java.awt.Color.BLUE);
      graphics.fillRect(32, 32, 64, 64);
    } finally {
      graphics.dispose();
    }
    var imageBytes = new ByteArrayOutputStream();
    assertTrue(ImageIO.write(pixels, "png", imageBytes));
    byte[] image = imageBytes.toByteArray();
    String filename = "TOOL-LIVE-" + UUID.randomUUID() + ".png";
    var photo = new MockMultipartFile("file", filename, "image/png", image);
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
      // 관리자 AI가 제공할 실행 상태를 테스트에서 대신 구성
      var state = new OrchestratorState(0L, "TEST", caseContext, List.of());
      var toolContext =
          new OrchestratorToolContext(loginId, state, null, null, null, null).toToolContext();
      var callback = ToolCallbacks.from(tools)[0];

      String output =
          callback.call("{\"request\":{\"evidenceIds\":[" + evidenceId + "]}}", toolContext);
      // 오케스트레이터가 받는 JSON을 공통 Result 객체 목록으로 복원해 반환 계약 확인
      List<EvidenceAnalysisResult> returned =
          jsonMapper.readValue(output, new TypeReference<List<EvidenceAnalysisResult>>() {});
      assertEquals(1, returned.size());
      assertEquals(caseId, returned.getFirst().getCaseId());
      assertEquals(evidenceId, returned.getFirst().getEvidenceId());
      assertEquals(AgentResultStatus.COMPLETED, returned.getFirst().getStatus());
      assertFalse(returned.getFirst().getSummary().isBlank());
      assertNull(returned.getFirst().getSafeErrorCode());
      assertEquals(returned, state.getEvidenceAnalysisResults());
      System.out.println(
          "LIVE PASS: EvidenceAnalysisRequest JSON accepted; List<EvidenceAnalysisResult> returned with correct case/evidence IDs, status and summary");
      var initial = jsonMapper.readTree(output).get(0);
      assertEquals("COMPLETED", initial.path("status").asString());
      assertEquals(
          initial.path("summary").asString(),
          state.getEvidenceAnalysisResults().getFirst().getSummary());
      var saved =
          jdbc.queryForMap(
              "SELECT description, case_evidences_analysis_status, updated_at, file_data FROM case_evidences WHERE id=?",
              evidenceId);
      assertEquals(initial.path("summary").asString(), saved.get("description"));
      assertEquals("COMPLETED", saved.get("case_evidences_analysis_status"));
      assertArrayEquals(image, (byte[]) saved.get("file_data"));
      System.out.println(
          "LIVE PASS: ToolCallback -> real Service/AI/DB; result state includes saved description");

      String repeatedOutput =
          callback.call(
              jsonMapper.writeValueAsString(
                  Map.of("request", Map.of("evidenceIds", List.of(evidenceId)))),
              toolContext);
      var repeated = jsonMapper.readTree(repeatedOutput).get(0);
      assertEquals("COMPLETED", repeated.path("status").asString());
      assertFalse(repeated.path("summary").asString().isBlank());
      assertEquals(1, state.getEvidenceAnalysisResults().size());
      assertEquals(
          repeated.path("summary").asString(),
          state.getEvidenceAnalysisResults().getFirst().getSummary());
      var after =
          jdbc.queryForMap(
              "SELECT description, case_evidences_analysis_status, updated_at, file_data FROM case_evidences WHERE id=?",
              evidenceId);
      assertEquals(saved.get("description"), after.get("description"));
      assertEquals(
          saved.get("case_evidences_analysis_status"), after.get("case_evidences_analysis_status"));
      assertEquals(output, repeatedOutput);
      assertEquals(saved.get("updated_at"), after.get("updated_at"));
      assertArrayEquals(image, (byte[]) after.get("file_data"));
      System.out.println(
          "LIVE PASS: repeated tool request reused the result without updating evidence");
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
