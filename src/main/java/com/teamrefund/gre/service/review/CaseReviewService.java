package com.teamrefund.gre.service.review;

import com.teamrefund.gre.ai.analysis.EvidenceAnalysisResult;
import com.teamrefund.gre.ai.orchestrator.AgentResultStatus;
import com.teamrefund.gre.ai.orchestrator.AgentStepResult;
import com.teamrefund.gre.ai.review.CaseReviewModel;
import com.teamrefund.gre.ai.review.CaseReviewRequest;
import com.teamrefund.gre.ai.review.CaseReviewResult;
import com.teamrefund.gre.exception.AgentException;
import com.teamrefund.gre.exception.OrchestratorFailure;
import com.teamrefund.gre.exception.OrchestratorRunCancelledException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/** DB 조회, 외부 AI 호출, 결과 검증을 분리해 지휘자에게 사건 요약을 반환합니다. */
@Service
@RequiredArgsConstructor
@Slf4j
public class CaseReviewService {
  private static final String FAILURE_CODE = "CASE_REVIEW_FAILED";
  // 토큰 수가 아닌 직렬화된 입력의 문자 수 상한입니다.
  private static final int MAX_SOURCE_LENGTH = 180_000;
  private final CaseReviewSourceService sources;
  private final CaseReviewModel model;
  private final JsonMapper jsonMapper;
  private final CaseReviewValidationService validation;

  /** 자료 조회 후 트랜잭션 밖에서 모델을 호출하고, 검증한 결과를 지휘자에게 반환합니다. */
  public CaseReviewResult review(
      String loginId, CaseReviewRequest request, Consumer<AgentStepResult> progress) {
    return review(loginId, request, progress, List.of());
  }

  public CaseReviewResult review(
      String loginId,
      CaseReviewRequest request,
      Consumer<AgentStepResult> progress,
      List<EvidenceAnalysisResult> analyses) {
    // 소유권 오류는 AI 작업 실패로 숨기지 않고 호출 계층에 전달합니다.
    var source =
        analyses.isEmpty()
            ? sources.load(loginId, request)
            : sources.load(loginId, request, analyses);
    long startedAt = System.nanoTime();
    log.info(
        "사건 검토 시작. runId={}, caseId={}, messageCount={}, evidenceCount={}, answerCount={}",
        request.getExecutionContext().getRunId(),
        source.getCaseContext().getCaseId(),
        source.getMessages().size(),
        source.getEvidences().size(),
        source.getAnswers().size());
    publish(
        request,
        progress,
        "PROCESSING",
        "이메일 %d건, 증빙 %d개, 이전 답변 %d개를 대조하고 있습니다."
            .formatted(
                source.getMessages().size(),
                source.getEvidences().size(),
                source.getAnswers().size()),
        null);
    CaseReviewResult result;
    String phase = "INPUT_BUDGET";
    try {
      if (jsonMapper.writeValueAsString(source).length() > MAX_SOURCE_LENGTH) {
        throw new IllegalStateException("Case review input exceeds the model budget");
      }
      // 일시적인 통신 오류는 모델 요청의 SDK 재시도 이후에만 여기로 전파됩니다.
      phase = "MODEL_CALL";
      result = model.review(source);
      phase = "RESPONSE_VALIDATION";
      validation.validateResult(source, result);
      phase = "RESULT_NORMALIZATION";
      // 모델이 누락하더라도 조회 생략·파일 원문 미분석 등의 한계는 결과에 남깁니다.
      var uncertainties = new ArrayList<>(result.getUncertainties());
      uncertainties.addAll(source.getLimitations());
      result.setUncertainties(uncertainties.stream().distinct().toList());
      // 모델이 출처를 인용한 것만으로 객관적인 검증 완료를 인정하지 않습니다.
      result.getVerifiedFacts().forEach(fact -> fact.setVerified(false));
    } catch (OrchestratorRunCancelledException exception) {
      throw exception;
    } catch (Exception exception) {
      // Run의 최종 실패 여부는 지휘자가 결정합니다. 여기서는 안전한 하위 작업 결과만 반환합니다.
      var code = OrchestratorFailure.classify(exception, FAILURE_CODE);
      log.warn(
          "사건 검토 실패. runId={}, caseId={}, phase={}, errorType={}, safeErrorCode={}, validationReason={}",
          request.getExecutionContext().getRunId(),
          source.getCaseContext().getCaseId(),
          phase,
          exception.getClass().getSimpleName(),
          code,
          "RESPONSE_VALIDATION".equals(phase)
                  && exception instanceof AgentException failure
                  && OrchestratorFailure.AI_RESPONSE_INVALID.equals(failure.getSafeErrorCode())
              ? exception.getMessage()
              : null);
      result =
          new CaseReviewResult(
              source.getCaseContext().getCaseId(),
              AgentResultStatus.FAILED,
              "사건 자료를 정리하지 못했습니다.",
              List.of(),
              List.of(),
              List.of(),
              List.of(),
              source.getLimitations(),
              code);
    }
    // 콜백의 저장·전송 오류를 모델 실패로 오인하지 않도록 모델 처리 예외 범위 밖에서 호출합니다.
    publish(
        request,
        progress,
        result.getStatus().name(),
        result.getStatus() == AgentResultStatus.COMPLETED
            ? "주문 및 요청 내용, 확인된 사실과 추가 확인 사항을 정리했습니다."
            : "사건 자료 정리에 실패했습니다.",
        result.getSafeErrorCode());
    log.info(
        "사건 검토 종료. runId={}, caseId={}, status={}, safeErrorCode={}, elapsedMs={}",
        request.getExecutionContext().getRunId(),
        result.getCaseId(),
        result.getStatus(),
        result.getSafeErrorCode(),
        (System.nanoTime() - startedAt) / 1_000_000);
    return result;
  }

  /** 원문이나 분석 결과 전체 대신 현재 단계의 안전한 진행 요약만 전달합니다. */
  private void publish(
      CaseReviewRequest request,
      Consumer<AgentStepResult> progress,
      String status,
      String summary,
      String errorCode) {
    if (progress == null) {
      return;
    }
    var execution = request.getExecutionContext();
    progress.accept(
        new AgentStepResult(
            execution.getStepId(),
            execution.getParentStepId(),
            "CASE_REVIEW",
            "사건 자료 정리",
            status,
            summary,
            errorCode));
  }
}
