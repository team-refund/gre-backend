package com.teamrefund.gre.ai.orchestrator;

import com.teamrefund.gre.exception.OrchestratorToolFailureException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import lombok.Getter;

/** 한 Worker 실행에서 도구가 실제로 처리한 작업과 실패 예산을 관리합니다. */
public final class OrchestratorToolAttempts {
  private static final int MAX_ATTEMPTS = 3;
  private final Map<String, Integer> failureCounts = new HashMap<>();
  private final Map<String, OrchestratorToolFailureException> failures = new HashMap<>();
  private final Set<Long> completedPhotos = new HashSet<>();
  @Getter private int executionCount;

  public void recordExecution() {
    executionCount++;
  }

  public void requireAvailable(String task) {
    if (!isAvailable(task)) {
      throw failures.get(task);
    }
  }

  public boolean isAvailable(String task) {
    var failure = failures.get(task);
    return failure == null || failure.getRemainingRetries() > 0;
  }

  public OrchestratorToolFailureException recordFailure(
      String task, String code, boolean transientFailure) {
    int failed = failureCounts.merge(task, 1, Integer::sum);
    var failure =
        new OrchestratorToolFailureException(
            code, transientFailure ? Math.max(0, MAX_ATTEMPTS - failed) : 0);
    failures.put(task, failure);
    return failure;
  }

  public Map<String, Integer> getRemainingRetries() {
    var remaining = new HashMap<String, Integer>();
    failures.forEach((task, failure) -> remaining.put(task, failure.getRemainingRetries()));
    return Map.copyOf(remaining);
  }

  public void clearFailure(String task) {
    failures.remove(task);
  }

  public boolean hasCompletedPhoto(long evidenceId) {
    return completedPhotos.contains(evidenceId);
  }

  public void recordCompletedPhoto(long evidenceId) {
    completedPhotos.add(evidenceId);
    clearFailure("photo:" + evidenceId);
  }
}
