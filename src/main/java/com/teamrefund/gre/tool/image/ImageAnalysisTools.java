package com.teamrefund.gre.tool.image;

import com.teamrefund.gre.ai.analysis.EvidenceAnalysisRequest;
import com.teamrefund.gre.ai.analysis.EvidenceAnalysisResult;
import com.teamrefund.gre.ai.orchestrator.AgentExecutionContext;
import com.teamrefund.gre.ai.orchestrator.OrchestratorState;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.exception.ErrorCode;
import com.teamrefund.gre.service.image.ImageAnalysisService;
import com.teamrefund.gre.tool.review.CaseReviewTools;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

/** 관리자 AI가 현재 사건에 속한 증빙 사진을 분석할 때 사용하는 도구입니다. */
@Component
@RequiredArgsConstructor
public class ImageAnalysisTools {
  public static final String LOGIN_ID = "loginId";
  public static final String STATE = "orchestratorState";

  private final ImageAnalysisService imageAnalysisService;

  @Tool(
      name = "analyze_evidence_image",
      description =
          "현재 사건의 증빙 사진을 분석합니다. 최초 분석은 사진 설명과 분석 상태를 DB에 저장하고, 재분석은 기존 설명을 유지한 채 새 결과를 반환합니다.")
  public List<EvidenceAnalysisResult> analyzeEvidenceImage(
      @ToolParam(description = "분석할 evidenceIds를 전달합니다. 실행·사건 정보는 서버에서 설정합니다.")
          EvidenceAnalysisRequest request,
      ToolContext context) {
    // 로그인 사용자와 사건은 모델 인수가 아닌 서버가 제공한 컨텍스트에서 확인
    if (context == null
        || !(context.getContext().get(LOGIN_ID) instanceof String loginId)
        || loginId.isBlank()
        || !(context.getContext().get(STATE) instanceof OrchestratorState state)
        || state.getCaseContext() == null
        || state.getCaseContext().getCaseId() == null) {
      throw new BusinessException(ErrorCode.FORBIDDEN);
    }

    if (request == null || request.getEvidenceIds() == null || request.getEvidenceIds().isEmpty()) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
    var ids = new LinkedHashSet<Long>();
    var allowedIds = state.getCaseContext().getEvidenceIds();
    for (Long evidenceId : request.getEvidenceIds()) {
      if (evidenceId == null || evidenceId <= 0)
        throw new BusinessException(ErrorCode.INVALID_REQUEST);
      if (allowedIds == null || !allowedIds.contains(evidenceId))
        throw new BusinessException(ErrorCode.FORBIDDEN);
      ids.add(evidenceId);
    }

    var scopedRequest =
        new EvidenceAnalysisRequest(
            new AgentExecutionContext(
                state.getRunId(),
                state.getCaseContext().getCaseId(),
                "image-analysis",
                "orchestrator"),
            state.getCaseContext(),
            List.copyOf(ids));
    var analyzed =
        context.getContext().get(CaseReviewTools.PROGRESS)
                instanceof CaseReviewTools.Progress progress
            ? imageAnalysisService.analyze(
                loginId, scopedRequest, () -> CaseReviewTools.checkCancellation(context), progress)
            : imageAnalysisService.analyze(loginId, scopedRequest);

    var results = new LinkedHashMap<Long, EvidenceAnalysisResult>();
    if (state.getEvidenceAnalysisResults() != null) {
      state
          .getEvidenceAnalysisResults()
          .forEach(result -> results.put(result.getEvidenceId(), result));
    }
    for (var result : analyzed) {
      results.remove(result.getEvidenceId());
      results.put(result.getEvidenceId(), result);
    }
    state.setEvidenceAnalysisResults(List.copyOf(results.values()));
    if (!analyzed.isEmpty()) {
      state.setCaseReviewResult(null);
      state.setPolicyReviewResult(null);
    }
    return analyzed;
  }
}
