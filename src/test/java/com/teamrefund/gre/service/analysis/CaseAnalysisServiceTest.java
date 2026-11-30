package com.teamrefund.gre.service.analysis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.teamrefund.gre.ai.analysis.CaseAnalysisModel;
import com.teamrefund.gre.ai.analysis.CaseAnalysisRequest;
import com.teamrefund.gre.ai.analysis.CaseAnalysisResult;
import com.teamrefund.gre.ai.analysis.CaseAnalysisSource;
import com.teamrefund.gre.ai.orchestrator.AgentExecutionContext;
import com.teamrefund.gre.ai.orchestrator.AgentResultStatus;
import com.teamrefund.gre.ai.orchestrator.AgentStepResult;
import com.teamrefund.gre.ai.orchestrator.CaseContext;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.exception.ErrorCode;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class CaseAnalysisServiceTest {
  private final CaseAnalysisSourceService sources = mock(CaseAnalysisSourceService.class);
  private final CaseAnalysisModel model = mock(CaseAnalysisModel.class);
  private final CaseAnalysisService service =
      new CaseAnalysisService(
          sources, model, JsonMapper.builder().build(), new CaseAnalysisValidationService());
  private final CaseAnalysisRequest request =
      new CaseAnalysisRequest(new AgentExecutionContext(11L, 7L, "analysis", "root"), null);
  private final ArrayList<AgentStepResult> progress = new ArrayList<>();
  private CaseAnalysisSource source;

  @BeforeEach
  void prepare() {
    var context =
        new CaseContext(
            7L,
            "ANALYZING",
            "REFUND_DELAY",
            "Store",
            "example.com",
            "ORDER",
            null,
            129000L,
            "Refund",
            List.of(),
            List.of(9L),
            List.of(10L));
    source =
        new CaseAnalysisSource(
            context, List.of(), List.of(), List.of(), List.of("No file content"));
    when(sources.load("test1", request)).thenReturn(source);
  }

  private CaseAnalysisResult result() {
    return new CaseAnalysisResult(
        7L,
        AgentResultStatus.COMPLETED,
        "Summary",
        List.of(new CaseContext.VerifiedFact("refund", "Requested", "EMAIL", "10", true)),
        List.of(10L),
        List.of(9L),
        List.of("Refund date"),
        List.of(),
        null);
  }

  @Test
  void returnsSourceLinkedResultAndSafeProgressInOrder() {
    when(model.analyze(source)).thenReturn(result());
    var result = service.analyze("test1", request, progress::add);
    assertThat(result.getStatus()).isEqualTo(AgentResultStatus.COMPLETED);
    assertThat(result.getVerifiedFacts().getFirst().isVerified()).isFalse();
    assertThat(result.getUncertainties()).contains("No file content");
    assertThat(progress)
        .extracting(AgentStepResult::getStatus)
        .containsExactly("PROCESSING", "COMPLETED");
    assertThat(progress)
        .allSatisfy(
            step -> {
              assertThat(step.getStepId()).isEqualTo("analysis");
              assertThat(step.getParentStepId()).isEqualTo("root");
            });
  }

  @Test
  void modelFailureReturnsSafeFailureWithoutLeakingMessage() {
    when(model.analyze(source)).thenThrow(new IllegalStateException("secret-token"));
    var result = service.analyze("test1", request, progress::add);
    assertThat(result.getStatus()).isEqualTo(AgentResultStatus.FAILED);
    assertThat(result.getSafeErrorCode()).isEqualTo("CASE_ANALYSIS_FAILED");
    assertThat(result.getSummary()).doesNotContain("secret-token");
    assertThat(progress)
        .extracting(AgentStepResult::getStatus)
        .containsExactly("PROCESSING", "FAILED");
  }

  @Test
  void rejectsUnknownEmailSource() {
    var result = result();
    result.getVerifiedFacts().getFirst().setSourceId("999");
    when(model.analyze(source)).thenReturn(result);
    assertThat(service.analyze("test1", request, null).getStatus())
        .isEqualTo(AgentResultStatus.FAILED);
  }

  @Test
  void rejectsReviewedEvidenceFromAnotherCase() {
    var result = result();
    result.setReviewedEvidenceIds(List.of(99L));
    when(model.analyze(source)).thenReturn(result);
    assertThat(service.analyze("test1", request, null).getStatus())
        .isEqualTo(AgentResultStatus.FAILED);
  }

  @Test
  void rejectsWrongCaseResult() {
    var result = result();
    result.setCaseId(8L);
    when(model.analyze(source)).thenReturn(result);
    assertThat(service.analyze("test1", request, null).getStatus())
        .isEqualTo(AgentResultStatus.FAILED);
  }

  @Test
  void rejectsNullModelOutput() {
    assertThat(service.analyze("test1", request, null).getStatus())
        .isEqualTo(AgentResultStatus.FAILED);
  }

  @Test
  void rejectsOversizedInputBeforeModelCall() {
    source.getCaseContext().setRequestedResolution("x".repeat(180001));
    assertThat(service.analyze("test1", request, null).getStatus())
        .isEqualTo(AgentResultStatus.FAILED);
    verifyNoInteractions(model);
  }

  @Test
  void ownershipFailureDoesNotCallModelOrEmitProgress() {
    when(sources.load("test1", request)).thenThrow(new BusinessException(ErrorCode.FORBIDDEN));
    assertThatThrownBy(() -> service.analyze("test1", request, progress::add))
        .isInstanceOf(BusinessException.class);
    verifyNoInteractions(model);
    assertThat(progress).isEmpty();
  }

  @Test
  void progressFailureIsNotReclassifiedAsModelFailure() {
    when(model.analyze(source)).thenReturn(result());
    assertThatThrownBy(
            () ->
                service.analyze(
                    "test1",
                    request,
                    step -> {
                      progress.add(step);
                      if ("COMPLETED".equals(step.getStatus())) {
                        throw new IllegalStateException("Progress persistence unavailable");
                      }
                    }))
        .isInstanceOf(IllegalStateException.class);
    assertThat(progress)
        .extracting(AgentStepResult::getStatus)
        .containsExactly("PROCESSING", "COMPLETED");
    verify(model, times(1)).analyze(source);
  }
}
