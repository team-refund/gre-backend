package com.teamrefund.gre.controller.orchestrator;

import com.teamrefund.gre.dto.response.cases.CaseRunAcceptedResponse;
import com.teamrefund.gre.dto.response.orchestrator.OrchestratorRunResponse;
import com.teamrefund.gre.service.orchestrator.OrchestratorEventService;
import com.teamrefund.gre.service.orchestrator.OrchestratorRetryService;
import com.teamrefund.gre.service.orchestrator.OrchestratorRunQueryService;
import java.security.Principal;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/api/orchestrator-runs")
@RequiredArgsConstructor
public class OrchestratorRunController {
  private final OrchestratorRunQueryService runQueryService;
  private final OrchestratorEventService eventService;
  private final OrchestratorRetryService retryService;

  @PostMapping("/{runId}/retry")
  public ResponseEntity<CaseRunAcceptedResponse> retry(
      Principal principal, @PathVariable("runId") long runId) {
    var run = retryService.retry(principal.getName(), runId);
    return ResponseEntity.accepted()
        .body(new CaseRunAcceptedResponse(run.getId(), run.getOrchestratorRunsStatus()));
  }

  // AI 실행의 진행 상태와 결과를 조회합니다.
  @GetMapping("/{runId}")
  public OrchestratorRunResponse getRun(Principal principal, @PathVariable("runId") long runId) {
    var run = runQueryService.getRun(principal.getName(), runId);
    return new OrchestratorRunResponse(
        run, runQueryService.getSteps(run), runQueryService.getCaseSummary(run));
  }

  // AI 실행 상태 변경을 SSE로 구독합니다.
  @GetMapping(path = "/{runId}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
  public SseEmitter streamEvents(Principal principal, @PathVariable("runId") long runId) {
    return eventService.subscribe(principal.getName(), runId);
  }
}
