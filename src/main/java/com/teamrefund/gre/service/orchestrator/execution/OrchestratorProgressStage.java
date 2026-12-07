package com.teamrefund.gre.service.orchestrator.execution;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
enum OrchestratorProgressStage {
  STARTING("사건 분석을 시작했어요."),
  REVIEWING("사건 자료를 검토하고 있어요."),
  ANALYZING_PHOTOS("첨부 사진을 분석하고 있어요."),
  ANALYZING_CASE("사건 자료와 근거를 정리하고 있어요."),
  REVIEWING_POLICY("반품·환불 정책을 확인하고 있어요."),
  DRAFTING_EMAIL("이메일 초안을 작성하고 있어요."),
  FINALIZING("분석 결과를 정리하고 있어요.");

  private final String message;
}
