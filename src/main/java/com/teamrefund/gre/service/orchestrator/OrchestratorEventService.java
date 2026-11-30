package com.teamrefund.gre.service.orchestrator;

import java.io.IOException;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@Service
public class OrchestratorEventService {
  private final Map<Long, Set<SseEmitter>> subscribers = new ConcurrentHashMap<>();

  public SseEmitter subscribe(long runId) {
    var emitter = new SseEmitter(60_000L);
    subscribers.compute(
        runId,
        (id, emitters) -> {
          var group = emitters == null ? ConcurrentHashMap.<SseEmitter>newKeySet() : emitters;
          group.add(emitter);
          return group;
        });
    emitter.onCompletion(() -> remove(runId, emitter));
    emitter.onTimeout(emitter::complete);
    emitter.onError(error -> remove(runId, emitter));
    send(runId, emitter);
    return emitter;
  }

  public void publish(long runId) {
    for (var emitter : subscribers.getOrDefault(runId, Set.of())) {
      send(runId, emitter);
    }
  }

  private void send(long runId, SseEmitter emitter) {
    try {
      emitter.send(SseEmitter.event().name("run-updated").data(Map.of("runId", runId)));
    } catch (IOException | IllegalStateException exception) {
      remove(runId, emitter);
      emitter.complete();
    }
  }

  private void remove(long runId, SseEmitter emitter) {
    subscribers.computeIfPresent(
        runId,
        (id, group) -> {
          group.remove(emitter);
          return group.isEmpty() ? null : group;
        });
  }
}
