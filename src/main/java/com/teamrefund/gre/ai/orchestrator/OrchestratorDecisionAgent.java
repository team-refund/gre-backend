package com.teamrefund.gre.ai.orchestrator;

import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.exception.ErrorCode;
import com.teamrefund.gre.exception.OrchestratorExecutionException;
import com.teamrefund.gre.exception.OrchestratorFailure;
import com.teamrefund.gre.exception.OrchestratorRunCancelledException;
import com.teamrefund.gre.exception.OrchestratorToolFailureException;
import com.teamrefund.gre.service.orchestrator.execution.OrchestratorValidationService;
import com.teamrefund.gre.tool.image.ImageAnalysisTools;
import com.teamrefund.gre.tool.policy.PolicyReviewTools;
import com.teamrefund.gre.tool.review.CaseReviewTools;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.ai.support.ToolCallbacks;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Responses API에서 추론 결과를 보존하며 도구를 순차 실행하고 다음 행동을 반환합니다. */
@Component
@Slf4j
public class OrchestratorDecisionAgent implements OrchestratorDecisionModel {
  private static final int MAX_RESPONSE_ROUNDS = 8;
  private final OrchestratorResponsesClient client;
  private final JsonMapper jsonMapper;
  private final String model;
  private final String reasoningEffort;
  private final Map<String, ToolCallback> toolCallbacks;
  private final BeanOutputConverter<OrchestratorDecision> decisionConverter =
      new BeanOutputConverter<>(OrchestratorDecision.class);

  public OrchestratorDecisionAgent(
      OrchestratorResponsesClient client,
      JsonMapper jsonMapper,
      CaseReviewTools reviewTools,
      PolicyReviewTools policyTools,
      ImageAnalysisTools imageTools,
      @Value("${gre.orchestrator.model}") String model,
      @Value("${gre.orchestrator.reasoning-effort}") String reasoningEffort) {
    this.client = client;
    this.jsonMapper = jsonMapper;
    this.model = model;
    this.reasoningEffort = reasoningEffort;
    this.toolCallbacks =
        Arrays.stream(ToolCallbacks.from(reviewTools, policyTools, imageTools))
            .collect(
                Collectors.toUnmodifiableMap(
                    tool -> tool.getToolDefinition().name(), tool -> tool));
  }

  @Override
  public OrchestratorDecision decide(
      OrchestratorState state, String systemPrompt, ToolContext toolContext) {
    var input = new ArrayList<Object>();
    input.add(Map.of("role", "user", "content", jsonMapper.writeValueAsString(state)));
    var scope = OrchestratorValidationService.requireToolContext(toolContext);
    var definitions = toolCallbacks.values().stream().map(this::createToolDefinition).toList();
    int stalledRounds = 0;
    for (int round = 1; round <= MAX_RESPONSE_ROUNDS; round++) {
      boolean finalOnly = round == MAX_RESPONSE_ROUNDS || stalledRounds >= 2;
      scope.checkCancellation();
      publishDecisionProgress(
          scope,
          "PROCESSING",
          finalOnly
              ? "수집된 근거로 최종 판단을 정리하고 있습니다."
              : round == 1
                  ? "사용자 요청과 보유 증빙을 보고 필요한 검토를 결정하고 있습니다."
                  : "도구가 반환한 근거를 검토해 다음 행동을 판단하고 있습니다.");
      var response =
          requestResponse(
              state.getRunId(),
              round,
              finalOnly ? systemPrompt + "\n지금까지 확보한 근거로 최종 판단만 반환하세요." : systemPrompt,
              input,
              finalOnly ? List.of() : definitions);
      scope.checkCancellation();
      var output = requireCompletedOutput(response);
      boolean requestedTool =
          output.stream().anyMatch(item -> "function_call".equals(item.get("type")));
      if (!finalOnly || !requestedTool) {
        publishDecisionProgress(
            scope, "COMPLETED", requestedTool ? "추가 검토에 필요한 작업을 선택했습니다." : "다음 행동을 결정했습니다.");
      }
      // 추론과 도구 호출을 원래 순서대로 보존합니다. 다음 요청에는 도구 반환값까지 포함합니다.
      input.addAll(output);
      if (finalOnly) {
        if (requestedTool) {
          throw new IllegalStateException("Orchestrator final response requested a tool");
        }
        return readDecision(state.getRunId(), output);
      }
      int before = scope.getAttempts().getExecutionCount();
      if (!executeTools(state.getRunId(), output, input, toolContext, scope)) {
        return readDecision(state.getRunId(), output);
      }
      stalledRounds = scope.getAttempts().getExecutionCount() == before ? stalledRounds + 1 : 0;
    }
    throw new IllegalStateException("Orchestrator tool round limit exceeded");
  }

  private void publishDecisionProgress(
      OrchestratorToolContext scope, String status, String summary) {
    var progress = scope.getProgress();
    if (progress != null) {
      progress.accept(
          new AgentStepResult(
              "orchestrator-decision",
              "orchestrator",
              "ORCHESTRATOR_DECISION",
              "지휘자 판단",
              status,
              summary,
              null));
    }
  }

  private Map<String, Object> requestResponse(
      long runId,
      int round,
      String systemPrompt,
      List<Object> input,
      List<Map<String, Object>> definitions) {
    long startedAt = System.nanoTime();
    log.info(
        "지휘자 모델 요청 시작. runId={}, round={}, model={}, reasoningEffort={}",
        runId,
        round,
        model,
        reasoningEffort);
    var response =
        client.create(
            model,
            Map.of(
                "instructions",
                systemPrompt + "\n\n" + decisionConverter.getFormat(),
                "reasoning",
                Map.of("effort", reasoningEffort),
                "tools",
                definitions,
                "parallel_tool_calls",
                false,
                "store",
                false,
                // 저장하지 않는 추론 결과도 후속 도구 호출에서 복원할 수 있게 받습니다.
                "include",
                List.of("reasoning.encrypted_content"),
                "input",
                List.copyOf(input)));
    log.info(
        "지휘자 모델 요청 완료. runId={}, round={}, status={}, elapsedMs={}",
        runId,
        round,
        response.get("status"),
        (System.nanoTime() - startedAt) / 1_000_000);
    return response;
  }

  private List<Map<String, Object>> requireCompletedOutput(Map<String, Object> response) {
    if (!"completed".equals(response.get("status"))) {
      throw new IllegalStateException("Orchestrator response did not complete");
    }
    var output = response.get("output");
    if (!(output instanceof List<?>)) {
      throw new IllegalStateException("Orchestrator response has no output");
    }
    return jsonMapper.convertValue(output, new TypeReference<List<Map<String, Object>>>() {});
  }

  /** 등록된 도구만 서버 컨텍스트로 실행합니다. 모델의 인수로 사용자·사건 범위를 바꾸지 않습니다. */
  private boolean executeTools(
      long runId,
      List<Map<String, Object>> output,
      List<Object> input,
      ToolContext context,
      OrchestratorToolContext scope) {
    boolean calledTool = false;
    for (var item : output) {
      if (!"function_call".equals(item.get("type"))) {
        continue;
      }
      scope.checkCancellation();
      if (calledTool) {
        input.add(
            Map.of(
                "type",
                "function_call_output",
                "call_id",
                item.get("call_id"),
                "output",
                "{\"safeErrorCode\":\"ONE_TOOL_PER_ROUND\"}"));
        continue;
      }
      calledTool = true;
      var tool = toolCallbacks.get(item.get("name"));
      if (tool == null) {
        throw new IllegalArgumentException("Unregistered orchestrator tool");
      }
      var result = executeTool(runId, tool, (String) item.get("arguments"), context);
      var outputWithRetryInfo =
          scope.getAttempts().getRemainingRetries().isEmpty()
              ? result
              : jsonMapper.writeValueAsString(
                  Map.of(
                      "result",
                      jsonMapper.readTree(result),
                      "remainingRetriesByTask",
                      scope.getAttempts().getRemainingRetries()));
      input.add(
          Map.of(
              "type",
              "function_call_output",
              "call_id",
              item.get("call_id"),
              "output",
              outputWithRetryInfo));
    }
    return calledTool;
  }

  private String executeTool(long runId, ToolCallback tool, String arguments, ToolContext context) {
    long startedAt = System.nanoTime();
    var toolName = tool.getToolDefinition().name();
    log.info("지휘자 도구 실행 시작. runId={}, tool={}", runId, toolName);
    try {
      var result = tool.call(arguments, context);
      log.info(
          "지휘자 도구 반환 완료. runId={}, tool={}, elapsedMs={}",
          runId,
          toolName,
          (System.nanoTime() - startedAt) / 1_000_000);
      return result;
    } catch (RuntimeException exception) {
      // Spring 도구 콜백이 감싼 정상 취소도 Worker의 취소 경로로 전달합니다.
      if (NestedExceptionUtils.getMostSpecificCause(exception)
          instanceof OrchestratorRunCancelledException cancelled) {
        throw cancelled;
      }
      if (NestedExceptionUtils.getMostSpecificCause(exception)
          instanceof OrchestratorToolFailureException failure) {
        return jsonMapper.writeValueAsString(
            Map.of(
                "safeErrorCode",
                failure.getSafeErrorCode(),
                "retryable",
                failure.getRemainingRetries() > 0,
                "remainingRetries",
                failure.getRemainingRetries()));
      }
      if (NestedExceptionUtils.getMostSpecificCause(exception) instanceof BusinessException failure
          && (failure.getErrorCode() == ErrorCode.FORBIDDEN
              || failure.getErrorCode() == ErrorCode.INVALID_REQUEST)) {
        return jsonMapper.writeValueAsString(
            Map.of(
                "safeErrorCode",
                failure.getErrorCode().name(),
                "retryable",
                false,
                "remainingRetries",
                0));
      }
      if (NestedExceptionUtils.getMostSpecificCause(exception)
          instanceof OrchestratorExecutionException failure) {
        throw failure;
      }
      log.warn(
          "지휘자 도구 실행 오류. runId={}, tool={}, errorType={}, elapsedMs={}",
          runId,
          toolName,
          exception.getClass().getSimpleName(),
          (System.nanoTime() - startedAt) / 1_000_000);
      throw exception;
    }
  }

  private OrchestratorDecision readDecision(long runId, List<Map<String, Object>> output) {
    var text = new StringBuilder();
    for (var item : output) {
      if (!"message".equals(item.get("type"))) {
        continue;
      }
      for (var part :
          jsonMapper.convertValue(
              item.get("content"), new TypeReference<List<Map<String, Object>>>() {})) {
        if ("output_text".equals(part.get("type"))) {
          text.append(part.get("text"));
        }
      }
    }
    OrchestratorDecision decision;
    try {
      decision = decisionConverter.convert(text.toString());
    } catch (JacksonException exception) {
      throw new OrchestratorExecutionException(OrchestratorFailure.AI_RESPONSE_INVALID, exception);
    }
    log.info(
        "지휘자 판단 반환. runId={}, nextAction={}, questionCount={}, hasDraftPurpose={}",
        runId,
        decision == null ? null : decision.getNextAction(),
        decision == null || decision.getRequiredInformation() == null
            ? 0
            : decision.getRequiredInformation().size(),
        decision != null && decision.getDraftPurpose() != null);
    return decision;
  }

  private Map<String, Object> createToolDefinition(ToolCallback tool) {
    var definition = tool.getToolDefinition();
    var parameters =
        jsonMapper.readValue(definition.inputSchema(), new TypeReference<Map<String, Object>>() {});
    return Map.of(
        "type",
        "function",
        "name",
        definition.name(),
        "description",
        definition.description(),
        "parameters",
        parameters,
        "strict",
        false);
  }
}
