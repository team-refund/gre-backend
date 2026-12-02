package com.teamrefund.gre.service.orchestrator.execution;

import com.teamrefund.gre.ai.orchestrator.AgentStepResult;
import com.teamrefund.gre.ai.orchestrator.OrchestratorEngine;
import com.teamrefund.gre.ai.orchestrator.OrchestratorState;
import com.teamrefund.gre.dao.orchestrator.OrchestratorRunDao;
import com.teamrefund.gre.exception.OrchestratorFailure;
import com.teamrefund.gre.exception.OrchestratorRunCancelledException;
import com.teamrefund.gre.service.orchestrator.context.OrchestratorContextService;
import com.teamrefund.gre.service.orchestrator.context.OrchestratorStateService;
import com.teamrefund.gre.service.orchestrator.event.OrchestratorEventService;
import com.teamrefund.gre.service.orchestrator.run.OrchestratorCompletionService;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/** Run을 선점하고 엔진 실행·결과 저장·최종 알림을 순서대로 처리합니다. */
@Service
@RequiredArgsConstructor
@Slf4j
public class OrchestratorRunWorker {
  private final OrchestratorRunDao runs;
  private final ObjectProvider<OrchestratorEngine> engines;
  private final OrchestratorEventService events;
  private final OrchestratorContextService contexts;
  private final OrchestratorCompletionService completion;
  private final OrchestratorStateService states;
  private final JsonMapper jsonMapper;

  public void execute(long runId) {
    // 선점한 실행만 처리하므로 큐 중복 등록으로 같은 Run을 다시 실행하지 않습니다.
    if (runs.claimPending(runId) != 1) {
      log.debug("Run 선점 생략. runId={}", runId);
      return;
    }
    long startedAt = System.nanoTime();
    try {
      states.start(runId);
      events.publish(runId);
      var run = runs.findById(runId);
      log.info(
          "Run 실행 시작. runId={}, caseId={}, triggerType={}",
          runId,
          run.getCaseId(),
          run.getTriggerType());
      var engine = engines.getIfAvailable();
      if (engine == null) {
        runs.markFailed(runId, "ORCHESTRATOR_ENGINE_UNAVAILABLE");
        return;
      }
      var prompt =
          new ClassPathResource("prompts/orchestrator/system.st")
              .getContentAsString(StandardCharsets.UTF_8);
      var state =
          new OrchestratorState(
              runId, run.getTriggerType(), contexts.load(run.getCaseId()), List.of());
      var result = engine.execute(state, prompt, step -> recordProgress(runId, step));
      // 완료 서비스의 트랜잭션이 커밋된 뒤 finally에서 최종 상태를 알립니다.
      completion.complete(runId, result, states.getSteps(runId));
      log.info(
          "Run 완료 처리 종료. runId={}, caseId={}, nextAction={}, elapsedMs={}",
          runId,
          run.getCaseId(),
          result.getNextAction(),
          (System.nanoTime() - startedAt) / 1_000_000);
    } catch (OrchestratorRunCancelledException exception) {
      log.info("대체된 Run 정상 중단. runId={}", runId);
    } catch (Exception exception) {
      log.error("Orchestrator run {} failed", runId, exception);
      var errorCode = OrchestratorFailure.classify(exception, "ORCHESTRATOR_EXECUTION_FAILED");
      recordFailure(runId, errorCode);
    } finally {
      // 메모리를 비운 뒤 구독자는 DB에 저장된 단계와 최종 상태를 조회합니다.
      states.remove(runId);
      events.publish(runId);
    }
  }

  /** 단계 스냅샷을 DB에 저장한 뒤 알립니다. 저장 실패는 실행 오류로 전달합니다. */
  private void recordProgress(long runId, AgentStepResult step) {
    states.update(runId, step);
    var snapshot = Map.of("steps", states.getSteps(runId));
    // 진행 저장은 PROCESSING 상태에서만 성공합니다. 실패한 경우에 취소 여부를 확인합니다.
    if (runs.updateProgress(runId, jsonMapper.writeValueAsString(snapshot)) != 1) {
      throwIfCancelled(runId);
      throw new IllegalStateException("Run progress was not saved");
    }
    log.info(
        "Run 단계 저장. runId={}, stepId={}, status={}, safeErrorCode={}",
        runId,
        step.getStepId(),
        step.getStatus(),
        step.getSafeErrorCode());
    events.publish(runId);
  }

  /** 실패 단계 저장이 실패해도 Run의 최종 실패 상태 기록은 시도합니다. */
  private void recordFailure(long runId, String errorCode) {
    var run = runs.findById(runId);
    if (run != null && "CANCELLED".equals(run.getOrchestratorRunsStatus())) {
      return;
    }
    try {
      states.update(
          runId,
          new AgentStepResult(
              "orchestrator",
              null,
              "ORCHESTRATOR",
              "사건 검토 지휘",
              "FAILED",
              "실행 중 오류가 발생해 중단했습니다.",
              errorCode));
      runs.updateProgress(
          runId, jsonMapper.writeValueAsString(Map.of("steps", states.getSteps(runId))));
    } finally {
      runs.markFailed(runId, errorCode);
    }
  }

  private void throwIfCancelled(long runId) {
    var run = runs.findById(runId);
    if (run != null && "CANCELLED".equals(run.getOrchestratorRunsStatus())) {
      throw new OrchestratorRunCancelledException(runId);
    }
  }
}
