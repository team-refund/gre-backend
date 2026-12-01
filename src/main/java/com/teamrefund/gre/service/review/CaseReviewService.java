package com.teamrefund.gre.service.review;

import com.teamrefund.gre.ai.orchestrator.AgentResultStatus;
import com.teamrefund.gre.ai.orchestrator.AgentStepResult;
import com.teamrefund.gre.ai.review.CaseReviewModel;
import com.teamrefund.gre.ai.review.CaseReviewRequest;
import com.teamrefund.gre.ai.review.CaseReviewResult;
import com.teamrefund.gre.ai.review.CaseReviewSource;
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
    // 소유권 오류는 AI 작업 실패로 숨기지 않고 호출 계층에 전달합니다.
    var source = sources.load(loginId, request);
    long startedAt = System.nanoTime();
    log.info(
        "사건 검토 시작. runId={}, caseId={}, messageCount={}, evidenceCount={}, answerCount={}",
        request.getExecutionContext().getRunId(),
        source.getCaseContext().getCaseId(),
        source.getMessages().size(),
        source.getEvidences().size(),
        source.getAnswers().size());
    publish(request, progress, "PROCESSING", "사건과 연결된 자료를 정리하고 있습니다.", null);
    CaseReviewResult result;
    try {
      if (jsonMapper.writeValueAsString(source).length() > MAX_SOURCE_LENGTH) {
        throw new IllegalStateException("Case review input exceeds the model budget");
      }
      // 일시적인 통신 오류는 모델 요청의 SDK 재시도 이후에만 여기로 전파됩니다.
      result = reviewAndValidate(source);
      // 모델이 누락하더라도 조회 생략·파일 원문 미분석 등의 한계는 결과에 남깁니다.
      var uncertainties = new ArrayList<>(result.getUncertainties());
      uncertainties.addAll(source.getLimitations());
      result.setUncertainties(uncertainties.stream().distinct().toList());
      // 모델이 출처를 인용한 것만으로 객관적인 검증 완료를 인정하지 않습니다.
      result.getVerifiedFacts().forEach(fact -> fact.setVerified(false));
    } catch (Exception exception) {
      // Run의 최종 실패 여부는 지휘자가 결정합니다. 여기서는 안전한 하위 작업 결과만 반환합니다.
      log.warn(
          "사건 검토 실패. runId={}, caseId={}, errorType={}",
          request.getExecutionContext().getRunId(),
          source.getCaseContext().getCaseId(),
          exception.getClass().getSimpleName());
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
              FAILURE_CODE);
    }
    // 콜백의 저장·전송 오류를 모델 실패로 오인하지 않도록 모델 처리 예외 범위 밖에서 호출합니다.
    publish(
        request,
        progress,
        result.getStatus().name(),
        result.getStatus() == AgentResultStatus.COMPLETED
            ? "사건 자료 정리를 완료했습니다."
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

  /** 통신 재시도와 별개로, 읽기 전용 모델 응답의 형식·출처 오류는 한 번만 교정합니다. */
  private CaseReviewResult reviewAndValidate(CaseReviewSource source) {
    var result = model.review(source);
    try {
      validation.validateResult(source, result);
      return result;
    } catch (IllegalStateException exception) {
      // 검증 서비스의 고정 코드만 전달하고 모델 응답 원문은 로그나 교정 지시에 넣지 않습니다.
      log.warn(
          "사건 검토 응답 교정 요청. caseId={}, validationError={}",
          source.getCaseContext().getCaseId(),
          exception.getMessage());
      return correctResponse(source, exception.getMessage());
    }
  }

  private CaseReviewResult correctResponse(CaseReviewSource source, String validationError) {
    var corrected = model.review(source, validationError);
    try {
      validation.validateResult(source, corrected);
      return corrected;
    } catch (IllegalStateException exception) {
      log.warn(
          "사건 검토 응답 교정 실패. caseId={}, validationError={}",
          source.getCaseContext().getCaseId(),
          exception.getMessage());
      throw exception;
    }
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
