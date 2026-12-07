package com.teamrefund.gre.controller.image;

import com.teamrefund.gre.ai.analysis.EvidenceAnalysisRequest;
import com.teamrefund.gre.ai.analysis.EvidenceAnalysisResult;
import com.teamrefund.gre.ai.orchestrator.AgentExecutionContext;
import com.teamrefund.gre.ai.orchestrator.CaseContext;
import com.teamrefund.gre.service.image.ImageAnalysisService;
import jakarta.validation.constraints.Positive;
import java.security.Principal;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 관리자 AI의 Tool 연결 전에 저장된 증빙 사진의 분석을 테스트하는 컨트롤러입니다. */
@RestController
@RequestMapping("/api/dev/evidence-analysis")
@RequiredArgsConstructor
public class EvidenceAnalysisTestController {
  private final ImageAnalysisService imageAnalysisService;

  // 사진을 다시 업로드하지 않고, DB에 저장된 사건 ID와 증빙 ID로 분석을 요청합니다.
  @PostMapping("/{caseId}/{evidenceId}")
  public ResponseEntity<EvidenceAnalysisResult> analyze(
      Principal principal,
      @PathVariable("caseId") long caseId,
      @Positive @PathVariable("evidenceId") long evidenceId) {
    // Service에서 권한 확인, 사진 분석, 최초 설명 저장을 처리하고 결과를 반환합니다.
    // 테스트용 API는 한 건의 증빙을 공통 요청 객체로 전달. 별도 Run을 만들지는 않음
    CaseContext caseContext =
        new CaseContext(
            caseId,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            List.of(),
            List.of(evidenceId),
            List.of());
    EvidenceAnalysisRequest request =
        new EvidenceAnalysisRequest(
            new AgentExecutionContext(null, caseId, "image-analysis-" + evidenceId, null),
            caseContext,
            List.of(evidenceId));
    return ResponseEntity.ok(imageAnalysisService.analyze(principal.getName(), request).getFirst());
  }
}
