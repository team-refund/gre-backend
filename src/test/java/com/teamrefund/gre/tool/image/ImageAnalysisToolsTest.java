package com.teamrefund.gre.tool.image;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.teamrefund.gre.ai.analysis.EvidenceAnalysisRequest;
import com.teamrefund.gre.ai.analysis.EvidenceAnalysisResult;
import com.teamrefund.gre.ai.orchestrator.AgentExecutionContext;
import com.teamrefund.gre.ai.orchestrator.AgentResultStatus;
import com.teamrefund.gre.ai.orchestrator.CaseContext;
import com.teamrefund.gre.ai.orchestrator.OrchestratorState;
import com.teamrefund.gre.ai.orchestrator.OrchestratorToolContext;
import com.teamrefund.gre.exception.AgentException;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.exception.ErrorCode;
import com.teamrefund.gre.service.image.ImageAnalysisService;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.support.ToolCallbacks;
import tools.jackson.databind.json.JsonMapper;

class ImageAnalysisToolsTest {
  private final ImageAnalysisService service = mock(ImageAnalysisService.class);
  private final ImageAnalysisTools tools = new ImageAnalysisTools(service);

  private OrchestratorState state() {
    CaseContext caseContext = mock(CaseContext.class);
    when(caseContext.getCaseId()).thenReturn(27L);
    when(caseContext.getEvidenceIds()).thenReturn(List.of(29L, 30L));
    return new OrchestratorState(10L, "TEST", caseContext, List.of());
  }

  private EvidenceAnalysisRequest request(Long... ids) {
    return new EvidenceAnalysisRequest(null, null, List.of(ids));
  }

  private ToolContext context(OrchestratorState state) {
    return new OrchestratorToolContext("user", state, null, null, null, null).toToolContext();
  }

  @Test
  void scopesRequestToServerStateAndReplacesOnlyTargetResult() {
    var state = state();
    var old = new EvidenceAnalysisResult(27L, 29L, AgentResultStatus.COMPLETED, "old", null);
    var other = new EvidenceAnalysisResult(27L, 30L, AgentResultStatus.COMPLETED, "other", null);
    var result = new EvidenceAnalysisResult(27L, 29L, AgentResultStatus.COMPLETED, "new", null);
    state.setEvidenceAnalysisResults(List.of(old, other));
    var request = request(29L);
    request.setExecutionContext(new AgentExecutionContext(999L, 999L, "wrong", null));
    when(service.analyze(eq("user"), any(EvidenceAnalysisRequest.class)))
        .thenReturn(List.of(result));

    assertEquals(List.of(result), tools.analyzeEvidenceImage(request, context(state)));
    var captor = ArgumentCaptor.forClass(EvidenceAnalysisRequest.class);
    verify(service).analyze(eq("user"), captor.capture());
    var actual = captor.getValue();
    assertEquals(10L, actual.getExecutionContext().getRunId());
    assertEquals(27L, actual.getExecutionContext().getCaseId());
    assertSame(state.getCaseContext(), actual.getCaseContext());
    assertEquals(List.of(29L), actual.getEvidenceIds());
    assertEquals(List.of(other, result), state.getEvidenceAnalysisResults());
  }

  @Test
  void toolCallbackAcceptsOriginalRequestContract() throws Exception {
    var state = state();
    var result =
        new EvidenceAnalysisResult(27L, 29L, AgentResultStatus.COMPLETED, "description", null);
    when(service.analyze(eq("user"), any(EvidenceAnalysisRequest.class)))
        .thenReturn(List.of(result));
    var callback = ToolCallbacks.from(tools)[0];
    var schema = new JsonMapper().readTree(callback.getToolDefinition().inputSchema());
    assertTrue(schema.path("properties").has("request"));
    assertFalse(schema.path("properties").has("context"));
    String output = callback.call("{\"request\":{\"evidenceIds\":[29]}}", context(state));
    assertEquals("COMPLETED", new JsonMapper().readTree(output).get(0).path("status").asString());
    assertEquals(List.of(result), state.getEvidenceAnalysisResults());
  }

  @Test
  void updatesResultsForMultipleEvidenceIds() {
    var state = state();
    when(service.analyze(eq("user"), any(EvidenceAnalysisRequest.class)))
        .thenAnswer(
            invocation -> {
              EvidenceAnalysisRequest request = invocation.getArgument(1);
              return request.getEvidenceIds().stream()
                  .map(
                      id ->
                          new EvidenceAnalysisResult(
                              27L, id, AgentResultStatus.COMPLETED, "description", null))
                  .toList();
            });
    var result = tools.analyzeEvidenceImage(request(29L, 30L, 29L), context(state));
    verify(service, times(1)).analyze(eq("user"), any(EvidenceAnalysisRequest.class));
    assertEquals(
        List.of(29L, 30L), result.stream().map(EvidenceAnalysisResult::getEvidenceId).toList());
    assertEquals(result, state.getEvidenceAnalysisResults());
  }

  @Test
  void storesFailedResultAndPropagatesThrownException() {
    var state = state();
    var failed =
        new EvidenceAnalysisResult(
            27L, 29L, AgentResultStatus.FAILED, "failed", "EVIDENCE_ANALYSIS_FAILED");
    when(service.analyze(eq("user"), any(EvidenceAnalysisRequest.class)))
        .thenReturn(List.of(failed));
    assertEquals(List.of(failed), tools.analyzeEvidenceImage(request(29L), context(state)));
    assertEquals(List.of(failed), state.getEvidenceAnalysisResults());
    var failure = new IllegalStateException("private error");
    when(service.analyze(eq("user"), any(EvidenceAnalysisRequest.class))).thenThrow(failure);
    assertSame(
        failure,
        assertThrows(
            IllegalStateException.class,
            () -> tools.analyzeEvidenceImage(request(29L), context(state))));
  }

  @Test
  void mixedPhotoRetryUsesOnlyTheTransientlyFailedPhoto() {
    var state = state();
    var context = context(state);
    var first = new EvidenceAnalysisResult(27L, 29L, AgentResultStatus.COMPLETED, "first", null);
    var transientFailure =
        new EvidenceAnalysisResult(
            27L, 30L, AgentResultStatus.FAILED, "retry", "AI_REQUEST_FAILED");
    var recovered =
        new EvidenceAnalysisResult(27L, 30L, AgentResultStatus.COMPLETED, "second", null);
    when(service.analyze(eq("user"), any(EvidenceAnalysisRequest.class)))
        .thenReturn(List.of(first, transientFailure), List.of(recovered));

    assertEquals(
        List.of(first, transientFailure), tools.analyzeEvidenceImage(request(29L, 30L), context));
    assertEquals(List.of(recovered, first), tools.analyzeEvidenceImage(request(30L, 29L), context));
    assertEquals(List.of(first, recovered), tools.analyzeEvidenceImage(request(29L, 30L), context));

    var requests = ArgumentCaptor.forClass(EvidenceAnalysisRequest.class);
    verify(service, times(2)).analyze(eq("user"), requests.capture());
    assertEquals(List.of(30L), requests.getValue().getEvidenceIds());
  }

  @Test
  void invalidPhotoIsNeverAnalyzedAgainWithTheSameRunContext() {
    var context = context(state());
    var invalid =
        new EvidenceAnalysisResult(
            27L, 29L, AgentResultStatus.FAILED, "Invalid", "INVALID_IMAGE_FORMAT");
    when(service.analyze(eq("user"), any(EvidenceAnalysisRequest.class)))
        .thenReturn(List.of(invalid));

    assertEquals(List.of(invalid), tools.analyzeEvidenceImage(request(29L), context));
    assertEquals(List.of(invalid), tools.analyzeEvidenceImage(request(29L), context));
    verify(service).analyze(eq("user"), any(EvidenceAnalysisRequest.class));
  }

  @Test
  void rejectsNonPositiveEvidenceIdBeforeCallingService() {
    var state = state();

    var failure =
        assertThrows(
            AgentException.class,
            () -> tools.analyzeEvidenceImage(request(29L, 0L), context(state)));

    assertEquals(ErrorCode.INVALID_REQUEST.getCode(), failure.getSafeErrorCode());
    assertEquals("evidenceIds", failure.getField());
    assertEquals("POSITIVE_IDS_REQUIRED", failure.getReason());
    verifyNoInteractions(service);
  }

  @Test
  void missingServerContextCannotInvokeAnalysis() {
    assertThrows(BusinessException.class, () -> tools.analyzeEvidenceImage(request(29L), null));
    assertThrows(
        BusinessException.class,
        () -> tools.analyzeEvidenceImage(request(29L), new ToolContext(Map.of())));
    verifyNoInteractions(service);
  }
}
