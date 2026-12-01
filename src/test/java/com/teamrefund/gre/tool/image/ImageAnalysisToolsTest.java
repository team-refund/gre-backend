package com.teamrefund.gre.tool.image;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.teamrefund.gre.ai.analysis.EvidenceAnalysisResult;
import com.teamrefund.gre.ai.orchestrator.AgentResultStatus;
import com.teamrefund.gre.ai.orchestrator.AgentStepResult;
import com.teamrefund.gre.ai.orchestrator.CaseContext;
import com.teamrefund.gre.ai.orchestrator.OrchestratorState;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.service.image.ImageAnalysisService;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.support.ToolCallbacks;
import tools.jackson.databind.json.JsonMapper;

class ImageAnalysisToolsTest {
  private final ImageAnalysisService service = mock(ImageAnalysisService.class);
  private final ImageAnalysisTools tools = new ImageAnalysisTools(service);

  private OrchestratorState state() {
    CaseContext caseContext = mock(CaseContext.class);
    when(caseContext.getCaseId()).thenReturn(27L);
    return new OrchestratorState(10L, "TEST", caseContext, List.of());
  }

  @Test
  void callsServiceWithServerScopeAndUpdatesOnlyTargetEvidenceResult() {
    var state = state();
    var old = new EvidenceAnalysisResult(27L, 29L, AgentResultStatus.COMPLETED, "以前", null);
    var other = new EvidenceAnalysisResult(27L, 30L, AgentResultStatus.COMPLETED, "他の写真", null);
    state.setEvidenceAnalysisResults(List.of(old, other));
    var result = new EvidenceAnalysisResult(27L, 29L, AgentResultStatus.COMPLETED, "注文番号123", null);
    when(service.analyze("user", 27, 29, "注文番号確認")).thenReturn(result);
    var context =
        new ToolContext(
            Map.of(ImageAnalysisTools.LOGIN_ID, "user", ImageAnalysisTools.STATE, state));

    assertSame(result, tools.analyzeEvidenceImage(29, "注文番号確認", context));
    verify(service).analyze("user", 27, 29, "注文番号確認");
    assertEquals(List.of(other, result), state.getEvidenceAnalysisResults());
  }

  @Test
  void toolCallbackAcceptsOmittedRequestAndHidesServerScopeFromModelSchema() throws Exception {
    var state = state();
    var result = new EvidenceAnalysisResult(27L, 29L, AgentResultStatus.COMPLETED, "사진 설명", null);
    when(service.analyze("user", 27, 29, null)).thenReturn(result);
    var callback = ToolCallbacks.from(tools)[0];
    var schema = new JsonMapper().readTree(callback.getToolDefinition().inputSchema());
    assertTrue(schema.path("properties").has("evidenceId"));
    assertTrue(schema.path("properties").has("analysisRequest"));
    assertFalse(schema.path("properties").has("loginId"));
    assertFalse(schema.path("properties").has("caseId"));
    assertFalse(schema.path("properties").has("context"));
    assertFalse(schema.path("required").toString().contains("analysisRequest"));
    var context =
        new ToolContext(
            Map.of(ImageAnalysisTools.LOGIN_ID, "user", ImageAnalysisTools.STATE, state));
    String output = callback.call("{\"evidenceId\":29}", context);
    assertTrue(output.contains("COMPLETED"));
    verify(service).analyze("user", 27, 29, null);
    assertEquals(List.of(result), state.getEvidenceAnalysisResults());
  }

  @Test
  void publishesProgressBeforeAnalysisAndCompletionAfterStateUpdate() {
    var state = state();
    var result = new EvidenceAnalysisResult(27L, 29L, AgentResultStatus.COMPLETED, "설명", null);
    List<AgentStepResult> steps = new ArrayList<>();
    Consumer<AgentStepResult> progress =
        step -> {
          if ("COMPLETED".equals(step.getStatus())) {
            assertEquals(List.of(result), state.getEvidenceAnalysisResults());
          }
          steps.add(step);
        };
    when(service.analyze("user", 27, 29, null))
        .thenAnswer(
            invocation -> {
              assertEquals(1, steps.size());
              assertEquals("PROCESSING", steps.getFirst().getStatus());
              return result;
            });
    var context =
        new ToolContext(
            Map.of(
                ImageAnalysisTools.LOGIN_ID,
                "user",
                ImageAnalysisTools.STATE,
                state,
                ImageAnalysisTools.PROGRESS,
                progress));
    tools.analyzeEvidenceImage(29, null, context);
    assertEquals(
        List.of("PROCESSING", "COMPLETED"),
        steps.stream().map(AgentStepResult::getStatus).toList());
    assertEquals("image-analysis-29", steps.getLast().getStepId());
    assertEquals("IMAGE_ANALYSIS", steps.getLast().getAgentOrTool());
  }

  @Test
  void publishesFailureForFailedResultAndThrownException() {
    var state = state();
    List<AgentStepResult> steps = new ArrayList<>();
    Consumer<AgentStepResult> progress = steps::add;
    var context =
        new ToolContext(
            Map.of(
                ImageAnalysisTools.LOGIN_ID,
                "user",
                ImageAnalysisTools.STATE,
                state,
                ImageAnalysisTools.PROGRESS,
                progress));
    var failed =
        new EvidenceAnalysisResult(
            27L, 29L, AgentResultStatus.FAILED, "실패", "EVIDENCE_ANALYSIS_FAILED");
    when(service.analyze("user", 27, 29, null)).thenReturn(failed);
    tools.analyzeEvidenceImage(29, null, context);
    assertEquals(
        List.of("PROCESSING", "FAILED"), steps.stream().map(AgentStepResult::getStatus).toList());
    assertEquals("EVIDENCE_ANALYSIS_FAILED", steps.getLast().getSafeErrorCode());
    assertEquals(List.of(failed), state.getEvidenceAnalysisResults());

    steps.clear();
    var failure = new IllegalStateException("private error");
    when(service.analyze("user", 27, 29, null)).thenThrow(failure);
    assertSame(
        failure,
        assertThrows(
            IllegalStateException.class, () -> tools.analyzeEvidenceImage(29, null, context)));
    assertEquals(
        List.of("PROCESSING", "FAILED"), steps.stream().map(AgentStepResult::getStatus).toList());
    assertFalse(steps.getLast().getSummary().contains("private error"));
  }

  @Test
  void missingServerContextCannotInvokeAnalysis() {
    assertThrows(BusinessException.class, () -> tools.analyzeEvidenceImage(29, null, null));
    assertThrows(
        BusinessException.class,
        () ->
            tools.analyzeEvidenceImage(
                29, null, new ToolContext(Map.of(ImageAnalysisTools.STATE, state()))));
    assertThrows(
        BusinessException.class,
        () ->
            tools.analyzeEvidenceImage(
                29, null, new ToolContext(Map.of(ImageAnalysisTools.LOGIN_ID, "user"))));
    verifyNoInteractions(service);
  }
}
