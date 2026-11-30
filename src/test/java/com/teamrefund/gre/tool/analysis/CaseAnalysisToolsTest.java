package com.teamrefund.gre.tool.analysis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.teamrefund.gre.ai.analysis.CaseAnalysisResult;
import com.teamrefund.gre.ai.orchestrator.AgentExecutionContext;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.service.analysis.CaseAnalysisService;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ToolContext;

class CaseAnalysisToolsTest {
  private final CaseAnalysisService service = mock(CaseAnalysisService.class);
  private final CaseAnalysisTools tools = new CaseAnalysisTools(service);

  @Test
  void rejectsMissingAuthenticatedContext() {
    assertThatThrownBy(() -> tools.analyzeCase(new ToolContext(Map.of())))
        .isInstanceOf(BusinessException.class);
    verifyNoInteractions(service);
  }

  @Test
  void rejectsMissingServerExecutionContext() {
    assertThatThrownBy(() -> tools.analyzeCase(new ToolContext(Map.of("loginId", "test1"))))
        .isInstanceOf(BusinessException.class);
    verifyNoInteractions(service);
  }

  @Test
  void usesServerSuppliedExecutionAndProgress() {
    var execution = new AgentExecutionContext(11L, 7L, "analysis", "root");
    CaseAnalysisTools.Progress callback = step -> {};
    var expected = new CaseAnalysisResult(7L, null, null, null, null, null, null, null, null);
    when(service.analyze(eq("test1"), any(), same(callback))).thenReturn(expected);
    var context =
        new ToolContext(
            Map.of(
                "loginId",
                "test1",
                CaseAnalysisTools.EXECUTION_CONTEXT,
                execution,
                CaseAnalysisTools.PROGRESS,
                callback));
    assertThat(tools.analyzeCase(context)).isSameAs(expected);
    verify(service)
        .analyze(
            eq("test1"),
            argThat(
                request ->
                    request.getExecutionContext() == execution && request.getCaseContext() == null),
            same(callback));
  }
}
