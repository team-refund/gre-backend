package com.teamrefund.gre.tool.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.teamrefund.gre.ai.orchestrator.AgentExecutionContext;
import com.teamrefund.gre.ai.orchestrator.AgentResultStatus;
import com.teamrefund.gre.ai.orchestrator.AgentStepResult;
import com.teamrefund.gre.ai.orchestrator.OrchestratorState;
import com.teamrefund.gre.ai.orchestrator.OrchestratorToolContext;
import com.teamrefund.gre.ai.review.CaseReviewResult;
import com.teamrefund.gre.service.review.CaseReviewService;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

class CaseReviewToolsTest {
  private final CaseReviewService service = mock(CaseReviewService.class);
  private final CaseReviewTools tools = new CaseReviewTools(service);

  @Test
  void usesServerSuppliedExecutionAndProgress() {
    var execution = new AgentExecutionContext(11L, 7L, "analysis", "root");
    Consumer<AgentStepResult> callback = step -> {};
    var expected =
        new CaseReviewResult(
            7L, AgentResultStatus.COMPLETED, null, null, null, null, null, null, null);
    when(service.review(eq("test1"), any(), same(callback))).thenReturn(expected);
    var context =
        new OrchestratorToolContext(
                "test1",
                new OrchestratorState(11, "CASE_CREATED", null, List.of()),
                execution,
                null,
                callback,
                null)
            .toToolContext();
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
