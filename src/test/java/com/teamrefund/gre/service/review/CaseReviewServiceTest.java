package com.teamrefund.gre.service.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.teamrefund.gre.ai.orchestrator.AgentExecutionContext;
import com.teamrefund.gre.ai.orchestrator.AgentResultStatus;
import com.teamrefund.gre.ai.orchestrator.AgentStepResult;
import com.teamrefund.gre.ai.orchestrator.CaseContext;
import com.teamrefund.gre.ai.review.CaseReviewModel;
import com.teamrefund.gre.ai.review.CaseReviewRequest;
import com.teamrefund.gre.ai.review.CaseReviewResult;
import com.teamrefund.gre.ai.review.CaseReviewSource;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.exception.ErrorCode;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class CaseReviewServiceTest {
  private final CaseReviewSourceService sources = mock(CaseReviewSourceService.class);
  private final CaseReviewModel model = mock(CaseReviewModel.class);
  private final CaseReviewService service =
      new CaseReviewService(
          sources, model, JsonMapper.builder().build(), new CaseReviewValidationService());
  private final CaseReviewRequest request =
      new CaseReviewRequest(new AgentExecutionContext(11L, 7L, "analysis", "root"), null);
  private final ArrayList<AgentStepResult> progress = new ArrayList<>();
  private CaseReviewSource source;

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
        new CaseReviewSource(context, List.of(), List.of(), List.of(), List.of("No file content"));
    when(sources.load("test1", request)).thenReturn(source);
  }

  private CaseReviewResult result() {
    return new CaseReviewResult(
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
    when(model.review(source)).thenReturn(result());
    var result = service.review("test1", request, progress::add);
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
    when(model.review(source)).thenThrow(new IllegalStateException("secret-token"));
    var result = service.review("test1", request, progress::add);
    assertThat(result.getStatus()).isEqualTo(AgentResultStatus.FAILED);
    assertThat(result.getSafeErrorCode()).isEqualTo("CASE_REVIEW_FAILED");
    assertThat(result.getSummary()).doesNotContain("secret-token");
    assertThat(progress)
        .extracting(AgentStepResult::getStatus)
        .containsExactly("PROCESSING", "FAILED");
  }

  @Test
  void reviewsCaseWithoutPhotosOrOtherEvidence() {
    source.getCaseContext().setEvidenceIds(List.of());
    source.setEvidences(List.of());
    var result = result();
    result.setReviewedEvidenceIds(List.of());
    when(model.review(source)).thenReturn(result);
    var reviewed = service.review("test1", request, progress::add);
    assertThat(reviewed.getStatus()).isEqualTo(AgentResultStatus.COMPLETED);
    assertThat(reviewed.getReviewedEvidenceIds()).isEmpty();
    assertThat(progress)
        .extracting(AgentStepResult::getStatus)
        .containsExactly("PROCESSING", "COMPLETED");
  }

  @Test
  void rejectsUnknownEmailSource() {
    var result = result();
    result.getVerifiedFacts().getFirst().setSourceId("999");
    when(model.review(source)).thenReturn(result);
    assertThat(service.review("test1", request, null).getStatus())
        .isEqualTo(AgentResultStatus.FAILED);
  }

  @Test
  void correctsInvalidSourceOnceBeforeReturningFailure() {
    var invalid = result();
    invalid.getVerifiedFacts().getFirst().setSourceId("999");
    when(model.review(source)).thenReturn(invalid);
    when(model.review(source, "UNKNOWN_FACT_SOURCE")).thenReturn(result());
    assertThat(service.review("test1", request, progress::add).getStatus())
        .isEqualTo(AgentResultStatus.COMPLETED);
    verify(model).review(source);
    verify(model).review(source, "UNKNOWN_FACT_SOURCE");
    assertThat(progress)
        .extracting(AgentStepResult::getStatus)
        .containsExactly("PROCESSING", "COMPLETED");
  }

  @Test
  void stopsAfterOneInvalidResponseCorrection() {
    when(model.review(source)).thenReturn(null);
    when(model.review(source, "INVALID_REVIEW_RESPONSE_SHAPE")).thenReturn(null);
    assertThat(service.review("test1", request, null).getStatus())
        .isEqualTo(AgentResultStatus.FAILED);
    verify(model).review(source);
    verify(model).review(source, "INVALID_REVIEW_RESPONSE_SHAPE");
    verifyNoMoreInteractions(model);
  }

  @Test
  void rejectsReviewedEvidenceFromAnotherCase() {
    var result = result();
    result.setReviewedEvidenceIds(List.of(99L));
    when(model.review(source)).thenReturn(result);
    assertThat(service.review("test1", request, null).getStatus())
        .isEqualTo(AgentResultStatus.FAILED);
  }

  @Test
  void rejectsWrongCaseResult() {
    var result = result();
    result.setCaseId(8L);
    when(model.review(source)).thenReturn(result);
    assertThat(service.review("test1", request, null).getStatus())
        .isEqualTo(AgentResultStatus.FAILED);
  }

  @Test
  void rejectsNullModelOutput() {
    assertThat(service.review("test1", request, null).getStatus())
        .isEqualTo(AgentResultStatus.FAILED);
  }

  @Test
  void rejectsOversizedInputBeforeModelCall() {
    source.getCaseContext().setRequestedResolution("x".repeat(180001));
    assertThat(service.review("test1", request, null).getStatus())
        .isEqualTo(AgentResultStatus.FAILED);
    verifyNoInteractions(model);
  }

  @Test
  void ownershipFailureDoesNotCallModelOrEmitProgress() {
    when(sources.load("test1", request)).thenThrow(new BusinessException(ErrorCode.FORBIDDEN));
    assertThatThrownBy(() -> service.review("test1", request, progress::add))
        .isInstanceOf(BusinessException.class);
    verifyNoInteractions(model);
    assertThat(progress).isEmpty();
  }

  @Test
  void progressFailureIsNotReclassifiedAsModelFailure() {
    when(model.review(source)).thenReturn(result());
    assertThatThrownBy(
            () ->
                service.review(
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
    verify(model, times(1)).review(source);
  }
}
