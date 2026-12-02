package com.teamrefund.gre.tool.review;

import com.teamrefund.gre.ai.orchestrator.AgentExecutionContext;
import com.teamrefund.gre.ai.orchestrator.AgentStepResult;
import com.teamrefund.gre.ai.orchestrator.OrchestratorState;
import com.teamrefund.gre.ai.review.CaseReviewRequest;
import com.teamrefund.gre.ai.review.CaseReviewResult;
import com.teamrefund.gre.service.review.CaseReviewService;
import com.teamrefund.gre.tool.image.ImageAnalysisTools;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.stereotype.Component;

/** 지휘자가 서버에서 제공한 사용자·Run·사건 범위 안에서만 호출하는 읽기 전용 도구입니다. */
@Component
@RequiredArgsConstructor
public class CaseReviewTools {
  public static final String CHECK_CANCELLATION = "checkRunCancellation";

  /** 서버에서 확인한 로그인 ID의 컨텍스트 키입니다. 모델이 직접 지정하지 않습니다. */
  public static final String LOGIN_ID = "loginId";

  /** 현재 Run·사건·단계를 지정하는 서버 실행 컨텍스트 키입니다. */
  public static final String EXECUTION_CONTEXT = "caseReviewExecutionContext";

  /** 분석 결과를 현재 지휘자 상태에 반영할 콜백 키입니다. */
  public static final String RESULT = "caseReviewResult";

  /** 지휘자의 진행 저장·SSE 처리로 연결할 콜백 키입니다. */
  public static final String PROGRESS = "caseReviewProgress";

  private final CaseReviewService service;

  /** 지휘자가 진행 저장·SSE 알림과 연결할 콜백입니다. */
  @FunctionalInterface
  public interface Progress extends Consumer<AgentStepResult> {}

  /** 검토 결과를 호출한 Run의 상태 객체에 전달합니다. */
  @FunctionalInterface
  public interface ResultConsumer extends Consumer<CaseReviewResult> {}

  @Tool(
      name = "review_case",
      description = "현재 사건의 DB 정보와 저장된 이메일·증빙 설명을 정리합니다. 상태 변경이나 메일 발송은 수행하지 않습니다.")
  public CaseReviewResult reviewCase(ToolContext context) {
    checkCancellation(context);
    // 도구 인수로 사용자나 사건을 받지 않고 서버가 주입한 컨텍스트를 사용합니다.
    var loginId = (String) context.getContext().get(LOGIN_ID);
    var execution = (AgentExecutionContext) context.getContext().get(EXECUTION_CONTEXT);
    var progress = context.getContext().get(PROGRESS);
    var request = new CaseReviewRequest(execution, null);
    Progress callback = progress instanceof Progress value ? value : null;
    var analyses =
        context.getContext().get(ImageAnalysisTools.STATE) instanceof OrchestratorState state
            ? state.getEvidenceAnalysisResults()
            : null;
    var result =
        analyses == null || analyses.isEmpty()
            ? service.review(loginId, request, callback)
            : service.review(loginId, request, callback, analyses);
    checkCancellation(context);
    if (context.getContext().get(RESULT) instanceof ResultConsumer consumer) {
      consumer.accept(result);
    }
    return result;
  }

  public static void checkCancellation(ToolContext context) {
    if (context.getContext().get(CHECK_CANCELLATION) instanceof Runnable check) {
      check.run();
    }
  }
}
