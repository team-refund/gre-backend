package com.teamrefund.gre.tool.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.teamrefund.gre.ai.orchestrator.AgentExecutionContext;
import com.teamrefund.gre.ai.review.CaseReviewResult;
import com.teamrefund.gre.service.review.CaseReviewService;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ToolContext;

class CaseReviewToolsTest {
  private final CaseReviewService service = mock(CaseReviewService.class);
  private final CaseReviewTools tools = new CaseReviewTools(service);

  @Test
  void usesServerSuppliedExecutionAndProgress() {
    var execution = new AgentExecutionContext(11L, 7L, "analysis", "root");
    CaseReviewTools.Progress callback = step -> {};
    var expected = new CaseReviewResult(7L, null, null, null, null, null, null, null, null);
    when(service.review(eq("test1"), any(), same(callback))).thenReturn(expected);
    var context =
        new ToolContext(
            Map.of(
                "loginId",
                "test1",
                CaseReviewTools.EXECUTION_CONTEXT,
                execution,
                CaseReviewTools.PROGRESS,
                callback));
    assertThat(tools.reviewCase(context)).isSameAs(expected);
    verify(service)
        .review(
            eq("test1"),
            argThat(
                request ->
                    request.getExecutionContext() == execution && request.getCaseContext() == null),
            same(callback));
  }
}
