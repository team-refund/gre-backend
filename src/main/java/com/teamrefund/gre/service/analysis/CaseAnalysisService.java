package com.teamrefund.gre.service.analysis;

import com.teamrefund.gre.ai.analysis.CaseAnalysisModel;
import com.teamrefund.gre.ai.analysis.CaseAnalysisRequest;
import com.teamrefund.gre.ai.analysis.CaseAnalysisResult;
import com.teamrefund.gre.ai.orchestrator.AgentResultStatus;
import com.teamrefund.gre.ai.orchestrator.AgentStepResult;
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
public class CaseAnalysisService {
  private static final String FAILURE_CODE = "CASE_ANALYSIS_FAILED";
  private static final int MAX_SOURCE_LENGTH = 180_000;
  private final CaseAnalysisSourceService sources;
  private final CaseAnalysisModel model;
  private final JsonMapper jsonMapper;
  private final CaseAnalysisValidationService validation;

  public CaseAnalysisResult analyze(
      String loginId, CaseAnalysisRequest request, Consumer<AgentStepResult> progress) {
    // 소유권 오류는 AI 작업 실패로 숨기지 않고 호출 계층에 전달합니다.
    var source = sources.load(loginId, request);
    publish(request, progress, "PROCESSING", "사건과 연결된 자료를 정리하고 있습니다.", null);
    CaseAnalysisResult result;
    try {
      if (jsonMapper.writeValueAsString(source).length() > MAX_SOURCE_LENGTH) {
        throw new IllegalStateException("Case analysis input exceeds the model budget");
      }
      result = model.analyze(source);
      validation.validateResult(source, result);
      var uncertainties = new ArrayList<>(result.getUncertainties());
      uncertainties.addAll(source.getLimitations());
      result.setUncertainties(uncertainties.stream().distinct().toList());
      // 모델이 출처를 인용한 것만으로 객관적인 검증 완료를 인정하지 않습니다.
      result.getVerifiedFacts().forEach(fact -> fact.setVerified(false));
    } catch (Exception exception) {
      log.warn(
          "Case analysis failed. runId={}, caseId={}, errorType={}",
          request.getExecutionContext().getRunId(),
          source.getCaseContext().getCaseId(),
          exception.getClass().getSimpleName());
      result =
          new CaseAnalysisResult(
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
    publish(
        request,
        progress,
        result.getStatus().name(),
        result.getStatus() == AgentResultStatus.COMPLETED
            ? "사건 자료 정리를 완료했습니다."
            : "사건 자료 정리에 실패했습니다.",
        result.getSafeErrorCode());
    return result;
  }

  private void publish(
      CaseAnalysisRequest request,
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
            "CASE_ANALYSIS",
            "사건 자료 정리",
            status,
            summary,
            errorCode));
  }
}
