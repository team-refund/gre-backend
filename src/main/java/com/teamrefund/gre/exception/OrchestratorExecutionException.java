package com.teamrefund.gre.exception;

import lombok.Getter;

/** 지휘자가 확정한 실행 실패의 공개 가능한 코드입니다. */
@Getter
public class OrchestratorExecutionException extends RuntimeException {
  private final String safeErrorCode;

  public OrchestratorExecutionException(String safeErrorCode, Throwable cause) {
    super(safeErrorCode, cause);
    this.safeErrorCode = safeErrorCode;
  }

  public OrchestratorExecutionException(String safeErrorCode) {
    super(safeErrorCode);
    this.safeErrorCode = safeErrorCode;
  }
}
