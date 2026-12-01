package com.teamrefund.gre.tool.image;

import com.teamrefund.gre.ai.analysis.EvidenceAnalysisResult;
import com.teamrefund.gre.ai.orchestrator.AgentResultStatus;
import com.teamrefund.gre.ai.orchestrator.AgentStepResult;
import com.teamrefund.gre.ai.orchestrator.OrchestratorState;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.exception.ErrorCode;
import com.teamrefund.gre.service.image.ImageAnalysisService;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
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
  // 관리자 AI가 정책·사건 검토 Tool에 전달하는 기존 진행 콜백과 같은 키 사용
  public static final String PROGRESS = "caseReviewProgress";

  private final ImageAnalysisService imageAnalysisService;

  @Tool(
      name = "analyze_evidence_image",
      description =
          "현재 사건의 증빙 사진을 분석합니다. 최초 분석은 사진 설명과 분석 상태를 DB에 저장하고, 재분석은 기존 설명을 유지한 채 새 결과를 반환합니다. 확인할 항목이 있으면 analysisRequest에 지정하세요.")
  public EvidenceAnalysisResult analyzeEvidenceImage(
      @ToolParam(description = "현재 사건에 첨부된 증빙자료 ID") long evidenceId,
      @ToolParam(description = "사진에서 확인할 내용. 생략하면 기본 사진 설명을 작성합니다.", required = false)
          String analysisRequest,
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

    // 최초 분석·재분석 모두 시작 알림을 전달. 증빙 DB 상태 변경과는 별개의 Run 진행 정보
    publish(context, evidenceId, "PROCESSING", "증빙 사진을 분석하고 있습니다.", null);
    EvidenceAnalysisResult result;
    try {
      result =
          imageAnalysisService.analyze(
              loginId, state.getCaseContext().getCaseId(), evidenceId, analysisRequest);
    } catch (RuntimeException exception) {
      // Service가 결과 객체 대신 예외로 종료돼도 진행 상태가 PROCESSING에 남지 않도록 알림
      publish(context, evidenceId, "FAILED", "증빙 사진 분석을 완료하지 못했습니다.", "EVIDENCE_ANALYSIS_FAILED");
      throw exception;
    }

    // 현재 Run의 상태에 결과를 반영. 같은 증빙의 이전 도구 결과는 새 결과로 교체
    List<EvidenceAnalysisResult> results = new ArrayList<>();
    if (state.getEvidenceAnalysisResults() != null) {
      for (EvidenceAnalysisResult previous : state.getEvidenceAnalysisResults()) {
        if (!Objects.equals(previous.getEvidenceId(), evidenceId)) {
          results.add(previous);
        }
      }
    }
    results.add(result);
    state.setEvidenceAnalysisResults(results);
    // 결과를 상태 객체에 반영한 뒤 종료 알림을 보내 관리자 AI가 최신 결과를 저장하도록 함
    boolean failed = result.getStatus() == AgentResultStatus.FAILED;
    publish(
        context,
        evidenceId,
        failed ? "FAILED" : "COMPLETED",
        failed ? "증빙 사진 분석을 완료하지 못했습니다." : "증빙 사진 분석을 완료했습니다.",
        result.getSafeErrorCode());
    return result;
  }

  // Tool이 SSE를 직접 전송하지 않고 관리자 AI의 진행 저장·SSE 콜백을 호출
  @SuppressWarnings("unchecked")
  private void publish(
      ToolContext context, long evidenceId, String status, String summary, String code) {
    if (context.getContext().get(PROGRESS) instanceof Consumer<?> callback) {
      Consumer<AgentStepResult> progress = (Consumer<AgentStepResult>) callback;
      progress.accept(
          new AgentStepResult(
              "image-analysis-" + evidenceId,
              "orchestrator",
              "IMAGE_ANALYSIS",
              "증빙 사진 분석",
              status,
              summary,
              code));
    }
  }
}
