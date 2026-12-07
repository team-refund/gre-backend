package com.teamrefund.gre.exception;

import lombok.Getter;

/** 에이전트 오류의 공개 코드와 도구 호출에 필요한 검증·재시도 정보를 담습니다. */
@Getter
public final class AgentException extends RuntimeException {
  private final String safeErrorCode;
  private final Integer remainingRetries;
  private final String field;
  private final String reason;

  public AgentException(String safeErrorCode) {
    this(safeErrorCode, null);
  }

  public AgentException(String safeErrorCode, Throwable cause) {
    this(safeErrorCode, safeErrorCode, cause, null, null, null);
  }

  private AgentException(
      String safeErrorCode,
      String message,
      Throwable cause,
      Integer remainingRetries,
      String field,
      String reason) {
    super(message, cause);
    this.safeErrorCode = safeErrorCode;
    this.remainingRetries = remainingRetries;
    this.field = field;
    this.reason = reason;
  }

  public static AgentException invalidInput(String field, String reason) {
    String code = ErrorCode.INVALID_REQUEST.getCode();
    return new AgentException(code, code, null, 0, field, reason);
  }

  public static AgentException invalidResponse(String reason) {
    return new AgentException(
        OrchestratorFailure.AI_RESPONSE_INVALID, reason, null, null, null, null);
  }

  public static AgentException toolFailure(String safeErrorCode, int remainingRetries) {
    return new AgentException(safeErrorCode, safeErrorCode, null, remainingRetries, null, null);
  }
}
