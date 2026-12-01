package com.teamrefund.gre.controller.image;

import com.teamrefund.gre.ai.analysis.EvidenceAnalysisResult;
import com.teamrefund.gre.service.cases.CaseService;
import java.security.Principal;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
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
  private final CaseService caseService;

  // 사진을 다시 업로드하지 않고, DB에 저장된 사건 ID와 증빙 ID로 분석을 요청합니다.
  @PostMapping("/{caseId}/{evidenceId}")
  public ResponseEntity<EvidenceAnalysisResult> analyze(
      Principal principal,
      @PathVariable("caseId") long caseId,
      @PathVariable("evidenceId") long evidenceId) {
    // 로그인한 사용자의 사건에 속한 증빙인지 확인합니다.
    caseService.getEvidence(principal.getName(), caseId, evidenceId);

    // TODO: 이미지 분석 Service를 작성한 뒤 호출하고 분석 결과를 반환합니다.
    return ResponseEntity.status(HttpStatus.NOT_IMPLEMENTED).build();
  }
}
