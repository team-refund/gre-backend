package com.teamrefund.gre.service.orchestrator.execution;

import com.teamrefund.gre.ai.orchestrator.AgentStepResult;
import com.teamrefund.gre.ai.orchestrator.OrchestratorEngine;
import com.teamrefund.gre.ai.orchestrator.OrchestratorState;
import com.teamrefund.gre.dao.orchestrator.OrchestratorRunDao;
import com.teamrefund.gre.exception.AgentException;
import com.teamrefund.gre.exception.OrchestratorFailure;
import com.teamrefund.gre.exception.OrchestratorRunCancelledException;
import com.teamrefund.gre.service.orchestrator.context.OrchestratorContextService;
import com.teamrefund.gre.service.orchestrator.context.OrchestratorStateService;
import com.teamrefund.gre.service.orchestrator.event.OrchestratorEventService;
import com.teamrefund.gre.service.orchestrator.run.OrchestratorCompletionService;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.io.ClassPathResource;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/** Run을 선점하고 엔진 실행·결과 저장·최종 알림을 순서대로 처리합니다. */
@Service
@RequiredArgsConstructor
@Slf4j
public class OrchestratorRunWorker {
  private static final Set<String> MEASURED_AGENTS =
      Set.of(
          "ORCHESTRATOR_DECISION",
          "EVIDENCE_ANALYSIS",
          "CASE_REVIEW",
          "POLICY_REVIEW",
          "EMAIL_DRAFT");

  private final OrchestratorRunDao runs;
  private final ObjectProvider<OrchestratorEngine> engines;
  private final OrchestratorEventService events;
  private final OrchestratorContextService contexts;
  private final OrchestratorCompletionService completion;
  private final OrchestratorStateService states;
  private final JsonMapper jsonMapper;
  private final MeterRegistry meterRegistry;
  private final Map<Long, PendingFailure> pendingFailures = new ConcurrentHashMap<>();

  public void execute(long runId) {
    // 선점한 실행만 처리하므로 큐 중복 등록으로 같은 Run을 다시 실행하지 않습니다.
    if (runs.claimPending(runId) != 1) {
      log.debug("Run 선점 생략. runId={}", runId);
      return;
    }
    long startedAt = System.nanoTime();
    var claimedAt = Instant.now();
    Instant createdAt = null;
    var outcome = "failed";
    Map<String, StepTiming> stepTimings = new HashMap<>();
    try {
      states.start(runId);
      events.publish(runId);
      publishProgress(runId, OrchestratorProgressStage.STARTING);
      var run = runs.findById(runId);
      createdAt = run.getCreatedAt();
      if (createdAt != null && !claimedAt.isBefore(createdAt)) {
        meterRegistry
            .timer("gre.orchestrator.run.duration", "phase", "queue", "outcome", "started")
            .record(Duration.between(createdAt, claimedAt));
      }
      log.info(
          "Run 실행 시작. runId={}, caseId={}, triggerType={}",
          runId,
          run.getCaseId(),
          run.getTriggerType());
      var engine = engines.getIfAvailable();
      if (engine == null) {
        throw new AgentException("ORCHESTRATOR_ENGINE_UNAVAILABLE");
      }
      var prompt =
          new ClassPathResource("prompts/orchestrator.txt")
              .getContentAsString(StandardCharsets.UTF_8);
      var state =
          new OrchestratorState(
              runId, run.getTriggerType(), contexts.load(run.getCaseId()), List.of());
      var result =
          engine.execute(
              state,
              prompt,
              step -> {
                recordStepTime(stepTimings, step);
                recordProgress(runId, step);
              });
      // 완료 서비스의 트랜잭션이 커밋된 뒤 finally에서 최종 상태를 알립니다.
      publishProgress(runId, OrchestratorProgressStage.FINALIZING);
      completion.complete(runId, result, states.getSteps(runId));
      outcome = "finished";
      log.info(
          "Run 완료 처리 종료. runId={}, caseId={}, nextAction={}, elapsedMs={}",
          runId,
          run.getCaseId(),
          result.getNextAction(),
          (System.nanoTime() - startedAt) / 1_000_000);
    } catch (OrchestratorRunCancelledException exception) {
      outcome = "cancelled";
      log.info("이미 실행 상태를 벗어난 Run 작업 중단. runId={}", runId);
    } catch (Exception exception) {
      recordFailure(runId, exception);
    } finally {
      for (var timing : stepTimings.values()) {
        recordAgentTime(timing, "interrupted");
      }
      meterRegistry
          .timer("gre.orchestrator.run.duration", "phase", "execution", "outcome", outcome)
          .record(System.nanoTime() - startedAt, TimeUnit.NANOSECONDS);
      var finishedAt = Instant.now();
      if (createdAt != null && !finishedAt.isBefore(createdAt)) {
        meterRegistry
            .timer("gre.orchestrator.run.duration", "phase", "total", "outcome", outcome)
            .record(Duration.between(createdAt, finishedAt));
      }
      // 메모리를 비운 뒤 구독자는 DB에 저장된 단계와 최종 상태를 조회합니다.
      states.remove(runId);
      events.publish(runId);
    }
  }

  private void recordStepTime(Map<String, StepTiming> timings, AgentStepResult step) {
    var agent = step.getAgentOrTool();
    if (agent == null || !MEASURED_AGENTS.contains(agent)) {
      return;
    }
    switch (step.getStatus()) {
      case "PROCESSING" ->
          timings.putIfAbsent(step.getStepId(), new StepTiming(agent, System.nanoTime()));
      case "COMPLETED", "FAILED", "CANCELLED" -> {
        var timing = timings.remove(step.getStepId());
        if (timing != null) {
          recordAgentTime(timing, step.getStatus().toLowerCase(Locale.ROOT));
        }
      }
      default -> {}
    }
  }

  private void recordAgentTime(StepTiming timing, String outcome) {
    meterRegistry
        .timer("gre.orchestrator.agent.duration", "agent", timing.agent(), "outcome", outcome)
        .record(System.nanoTime() - timing.startedAt(), TimeUnit.NANOSECONDS);
  }

  private record StepTiming(String agent, long startedAt) {}

  /** 단계 스냅샷을 DB에 저장한 뒤 알립니다. 저장 실패는 실행 오류로 전달합니다. */
  private void recordProgress(long runId, AgentStepResult step) {
    states.update(runId, step);
    var snapshot = Map.of("steps", states.getSteps(runId));
    // 진행 저장은 PROCESSING 상태에서만 성공합니다. 갱신이 밀렸다면 현재 상태를 다시 확인합니다.
    if (runs.updateProgress(runId, jsonMapper.writeValueAsString(snapshot)) != 1) {
      var run = runs.findById(runId);
      if (run != null && !"PROCESSING".equals(run.getOrchestratorRunsStatus())) {
        throw new OrchestratorRunCancelledException(runId, run.getOrchestratorRunsStatus());
      }
      throw new IllegalStateException("Run progress was not saved");
    }
    if ("PROCESSING".equals(step.getStatus())) {
      publishStepProgress(runId, step);
    }
    log.info(
        "Run 단계 저장. runId={}, stepId={}, status={}, safeErrorCode={}",
        runId,
        step.getStepId(),
        step.getStatus(),
        step.getSafeErrorCode());
    events.publish(runId);
  }

  private void publishStepProgress(long runId, AgentStepResult step) {
    var stage =
        switch (step.getAgentOrTool()) {
          case "ORCHESTRATOR_DECISION" -> OrchestratorProgressStage.REVIEWING;
          case "EVIDENCE_ANALYSIS" -> OrchestratorProgressStage.ANALYZING_PHOTOS;
          case "CASE_REVIEW" -> OrchestratorProgressStage.ANALYZING_CASE;
          case "POLICY_REVIEW" -> OrchestratorProgressStage.REVIEWING_POLICY;
          case "EMAIL_DRAFT" -> OrchestratorProgressStage.DRAFTING_EMAIL;
          case null, default -> null;
        };
    if (stage == null) {
      return;
    }
    // 판단 문구와 사진 순서는 서버가 생성한 PROCESSING 요약에서 가져옵니다.
    if ((stage == OrchestratorProgressStage.REVIEWING
            || stage == OrchestratorProgressStage.ANALYZING_PHOTOS)
        && step.getSummary() != null
        && !step.getSummary().isBlank()) {
      events.publishProgress(runId, stage.name(), step.getSummary());
      return;
    }
    publishProgress(runId, stage);
  }

  private void publishProgress(long runId, OrchestratorProgressStage stage) {
    events.publishProgress(runId, stage.name(), stage.getMessage());
  }

  private void recordFailure(long runId, Exception exception) {
    var activeSteps =
        states.getSteps(runId).stream()
            .filter(step -> "PROCESSING".equals(step.getStatus()))
            .toList();
    var errorCode = OrchestratorFailure.classify(exception, "ORCHESTRATOR_EXECUTION_FAILED");
    String snapshot = null;
    try {
      for (var step : activeSteps) {
        if (!"orchestrator".equals(step.getStepId())) {
          states.update(
              runId,
              new AgentStepResult(
                  step.getStepId(),
                  step.getParentStepId(),
                  step.getAgentOrTool(),
                  step.getLabel(),
                  "FAILED",
                  "작업을 완료하지 못했습니다.",
                  errorCode));
        }
      }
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
      snapshot = jsonMapper.writeValueAsString(Map.of("steps", states.getSteps(runId)));
    } catch (RuntimeException snapshotFailure) {
      if (snapshotFailure != exception) {
        exception.addSuppressed(snapshotFailure);
      }
    }
    var failure = new PendingFailure(errorCode, snapshot);
    try {
      if (runs.markFailed(runId, failure.errorCode(), failure.snapshot()) == 0) {
        log.info("Run failure update skipped. runId={}, code={}", runId, errorCode);
        return;
      }
    } catch (RuntimeException persistenceFailure) {
      pendingFailures.put(runId, failure);
      if (persistenceFailure != exception) {
        exception.addSuppressed(persistenceFailure);
      }
    }
    log.error("Orchestrator run {} failed. code={}", runId, errorCode, exception);
  }

  @Scheduled(fixedDelay = 5000)
  void retryPendingFailureWrites() {
    pendingFailures.forEach(
        (runId, failure) -> {
          int updated;
          try {
            updated = runs.markFailed(runId, failure.errorCode(), failure.snapshot());
          } catch (RuntimeException exception) {
            log.debug("Run failure write is still pending. runId={}", runId, exception);
            return;
          }
          pendingFailures.remove(runId, failure);
          if (updated == 1) {
            log.info("Run failure write recovered. runId={}, code={}", runId, failure.errorCode());
            events.publish(runId);
          }
        });
  }

  private record PendingFailure(String errorCode, String snapshot) {}
}
