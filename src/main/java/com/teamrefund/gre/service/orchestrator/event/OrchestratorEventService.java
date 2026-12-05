package com.teamrefund.gre.service.orchestrator.event;

import com.teamrefund.gre.dto.response.orchestrator.RunProgressEventResponse;
import com.teamrefund.gre.dto.response.orchestrator.RunProgressResponse;
import com.teamrefund.gre.dto.response.orchestrator.RunStepResponse;
import com.teamrefund.gre.entity.orchestrator.OrchestratorRun;
import com.teamrefund.gre.service.orchestrator.run.OrchestratorRunQueryService;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import lombok.AllArgsConstructor;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** Run별 SSE 구독을 관리하고 권한을 확인한 현재 상태만 전달합니다. */
@Service
@RequiredArgsConstructor
public class OrchestratorEventService {
  private final OrchestratorRunQueryService queries;
  private final Map<Long, Set<Subscription>> subscribers = new ConcurrentHashMap<>();

  public SseEmitter subscribe(String loginId, long runId) {
    // 구독 등록 전에 권한을 확인합니다. 재접속도 현재 상태부터 받습니다.
    queries.getRun(loginId, runId);
    // 작업 시간으로 연결을 제한하지 않고, 완료·실패·연결 단절 시 정리합니다.
    var emitter = new SseEmitter(0L);
    var subscription = new Subscription(loginId, emitter);
    emitter.onCompletion(() -> remove(runId, subscription));
    emitter.onTimeout(() -> close(runId, subscription));
    emitter.onError(error -> remove(runId, subscription));
    synchronized (subscription) {
      subscribers.compute(
          runId,
          (id, group) -> {
            var target = group == null ? ConcurrentHashMap.<Subscription>newKeySet() : group;
            target.add(subscription);
            return target;
          });
      send(runId, subscription);
    }
    return emitter;
  }

  public void publish(long runId) {
    for (var subscription : subscribers.getOrDefault(runId, Set.of())) {
      send(runId, subscription);
    }
  }

  public void publishProgress(long runId, String stage, String message) {
    var response = new RunProgressEventResponse(stage, message);
    for (var subscription : subscribers.getOrDefault(runId, Set.of())) {
      sendEvent(runId, subscription, SseEmitter.event().name("run-progress").data(response));
    }
  }

  @Scheduled(fixedDelay = 15_000)
  public void heartbeat() {
    subscribers.forEach(
        (runId, group) -> group.forEach(subscription -> sendHeartbeat(runId, subscription)));
  }

  /** 모델 응답 대기 중에도 연결을 유지하고, 끊어진 연결은 구독 목록에서 제거합니다. */
  private void sendHeartbeat(long runId, Subscription subscription) {
    sendEvent(runId, subscription, SseEmitter.event().comment("keepalive"));
  }

  private void sendEvent(long runId, Subscription subscription, SseEmitter.SseEventBuilder event) {
    synchronized (subscription) {
      try {
        subscription.emitter.send(event);
      } catch (IOException | RuntimeException exception) {
        remove(runId, subscription);
      }
    }
  }

  private void send(long runId, Subscription subscription) {
    // 초기 전송·진행 알림·하트비트가 같은 연결에 동시에 쓰이지 않도록 직렬화합니다.
    synchronized (subscription) {
      OrchestratorRun run;
      RunProgressResponse response;
      try {
        run = queries.getRun(subscription.loginId, runId);
        response = createResponse(run);
      } catch (RuntimeException exception) {
        close(runId, subscription);
        return;
      }

      try {
        subscription.emitter.send(SseEmitter.event().name("run-updated").data(response));
      } catch (IOException | RuntimeException exception) {
        remove(runId, subscription);
        return;
      }
      if (Set.of("COMPLETED", "FAILED", "CANCELLED").contains(run.getOrchestratorRunsStatus())) {
        close(runId, subscription);
      }
    }
  }

  /** 내부 도구 정보와 예외 원문을 제외하고 화면용 DTO와 허용된 오류 코드로 변환합니다. */
  private RunProgressResponse createResponse(OrchestratorRun run) {
    boolean completed = "COMPLETED".equals(run.getOrchestratorRunsStatus());
    List<RunStepResponse> steps =
        completed ? List.of() : queries.getSteps(run).stream().map(RunStepResponse::new).toList();
    var response = new RunProgressResponse(run, steps);
    if (completed) {
      response.setCaseSummary(queries.getCaseSummary(run));
    }
    if ("FAILED".equals(run.getOrchestratorRunsStatus())) {
      var error = run.getErrorMessage();
      response.setSafeErrorCode(
          error != null
                  && Set.of(
                          "AI_REQUEST_FAILED",
                          "AI_RESPONSE_INVALID",
                          "CASE_REVIEW_FAILED",
                          "POLICY_REVIEW_FAILED",
                          "EMAIL_DRAFT_GENERATION_FAILED",
                          "CASE_ANALYSIS_FAILED",
                          "ORCHESTRATOR_EXECUTION_FAILED",
                          "ORCHESTRATOR_ENGINE_UNAVAILABLE")
                      .contains(error)
              ? error
              : "ORCHESTRATOR_EXECUTION_FAILED");
    }
    return response;
  }

  private void close(long runId, Subscription subscription) {
    // 초기 전송에서 핸들러 연결 전에 완료되어도 구독은 즉시 제거합니다.
    remove(runId, subscription);
    try {
      subscription.emitter.complete();
    } catch (IllegalStateException ignored) {
      // 응답 완료와 클라이언트 연결 종료가 겹치면 서블릿 비동기 요청이 이미 닫혀 있을 수 있습니다.
    }
  }

  private void remove(long runId, Subscription subscription) {
    subscribers.computeIfPresent(
        runId,
        (id, group) -> {
          group.remove(subscription);
          return group.isEmpty() ? null : group;
        });
  }

  @AllArgsConstructor
  private static class Subscription {
    private final String loginId;
    private final SseEmitter emitter;
  }
}
