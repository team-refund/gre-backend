package com.teamrefund.gre.service.orchestrator;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.teamrefund.gre.ai.analysis.CaseAnalysisResult;
import com.teamrefund.gre.ai.orchestrator.*;
import com.teamrefund.gre.exception.OrchestratorExecutionException;
import com.teamrefund.gre.tool.analysis.CaseAnalysisTools;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ToolContext;
import tools.jackson.databind.json.JsonMapper;

class DefaultOrchestratorEngineTest {
  private final OrchestratorDecisionModel model = mock(OrchestratorDecisionModel.class);
  private final OrchestratorOwnerService owners = mock(OrchestratorOwnerService.class);
  private final DefaultOrchestratorEngine engine =
      new DefaultOrchestratorEngine(
          model, owners, new OrchestratorValidationService(), JsonMapper.builder().build());

  private OrchestratorState state() {
    when(owners.requireLoginId(any())).thenReturn("test1");
    return new OrchestratorState(
        11,
        "CASE_CREATED",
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
            List.of()),
        List.of());
  }

  @Test
  void modelChoosesToolAndResultFlowsIntoState() {
    var state = state();
    var analysis =
        new CaseAnalysisResult(
            7L,
            AgentResultStatus.COMPLETED,
            "Summary",
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            null);
    when(model.decide(eq(state), anyString(), any()))
        .thenAnswer(
            call -> {
              ToolContext context = call.getArgument(2);
              assertThat(context.getContext().get(CaseAnalysisTools.LOGIN_ID)).isEqualTo("test1");
              ((CaseAnalysisTools.ResultConsumer)
                      context.getContext().get(CaseAnalysisTools.RESULT))
                  .accept(analysis);
              return new OrchestratorDecision(
                  NextAction.FINISH_RUN, "Reviewed", List.of(), List.of(), null);
            });
    var steps = new ArrayList<AgentStepResult>();
    var result = engine.execute(state, "prompt", steps::add);
    assertThat(state.getCaseAnalysisResult()).isSameAs(analysis);
    assertThat(result.getResultData()).contains("caseAnalysisResult");
    assertThat(steps)
        .extracting(AgentStepResult::getStatus)
        .containsExactly("PROCESSING", "COMPLETED");
  }

  @Test
  void mayAskForEssentialInputWithoutInvokingAnalysis() {
    var state = state();
    var question = new RequiredInformation("order", "Order?", "TEXT", List.of(), true);
    when(model.decide(eq(state), anyString(), any()))
        .thenReturn(
            new OrchestratorDecision(
                NextAction.REQUEST_USER_INFO, "Missing order", List.of(), List.of(question), null));
    var result = engine.execute(state, "prompt", step -> {});
    assertThat(state.getCaseAnalysisResult()).isNull();
    assertThat(result.getNextAction()).isEqualTo("REQUEST_USER_INFO");
  }

  @Test
  void rejectsCompletionWithoutActualToolResult() {
    var state = state();
    when(model.decide(eq(state), anyString(), any()))
        .thenReturn(
            new OrchestratorDecision(
                NextAction.FINISH_RUN, "Reviewed", List.of(), List.of(), null));
    assertThatThrownBy(() -> engine.execute(state, "prompt", step -> {}))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void subAgentFailureIsClassifiedByOrchestrator() {
    var state = state();
    when(model.decide(eq(state), anyString(), any()))
        .thenAnswer(
            call -> {
              ToolContext context = call.getArgument(2);
              ((CaseAnalysisTools.ResultConsumer)
                      context.getContext().get(CaseAnalysisTools.RESULT))
                  .accept(
                      new CaseAnalysisResult(
                          7L,
                          AgentResultStatus.FAILED,
                          "Failed",
                          List.of(),
                          List.of(),
                          List.of(),
                          List.of(),
                          List.of(),
                          "CASE_ANALYSIS_FAILED"));
              return null;
            });
    assertThatThrownBy(() -> engine.execute(state, "prompt", step -> {}))
        .isInstanceOfSatisfying(
            OrchestratorExecutionException.class,
            error -> assertThat(error.getSafeErrorCode()).isEqualTo("CASE_ANALYSIS_FAILED"));
  }
}
