package com.teamrefund.gre.exception;

import lombok.Getter;

/** 모델에 반환할 수 있는 도구 실패와 현재 작업의 남은 시도 횟수입니다. */
@Getter
public final class OrchestratorToolFailureException extends RuntimeException {
  private final String safeErrorCode;
  private final int remainingRetries;

  public OrchestratorToolFailureException(String safeErrorCode, int remainingRetries) {
    super(safeErrorCode);
    this.safeErrorCode = safeErrorCode;
    this.remainingRetries = remainingRetries;
  }
}
