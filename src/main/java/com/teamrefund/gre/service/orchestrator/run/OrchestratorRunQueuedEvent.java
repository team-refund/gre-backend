package com.teamrefund.gre.service.orchestrator.run;

import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Data;

/** 새로 등록한 Run을 커밋 후 실행기에 전달하는 내부 이벤트입니다. */
@Data
@AllArgsConstructor
public class OrchestratorRunQueuedEvent {
  private long runId;
  private List<Long> cancelledRunIds;

  public OrchestratorRunQueuedEvent(long runId) {
    this(runId, List.of());
  }
}
