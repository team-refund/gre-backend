package com.teamrefund.gre.exception;

import com.openai.errors.OpenAIIoException;
import com.openai.errors.OpenAIServiceException;
import java.util.Set;

/** 새 Run으로 복구할 수 있는 실패만 명시적으로 허용합니다. 일반 오류는 재실행하지 않습니다. */
public final class OrchestratorFailure {
  public static final String AI_REQUEST_FAILED = "AI_REQUEST_FAILED";
  public static final String AI_RESPONSE_INVALID = "AI_RESPONSE_INVALID";
  public static final String EMAIL_DRAFT_GENERATION_FAILED = "EMAIL_DRAFT_GENERATION_FAILED";
  private static final Set<String> RETRYABLE_CODES = Set.of(AI_REQUEST_FAILED, AI_RESPONSE_INVALID);

  private OrchestratorFailure() {}

  public static boolean isRetryable(String code) {
    return code != null && RETRYABLE_CODES.contains(code);
  }

  public static String classify(Throwable exception, String fallback) {
    String code = fallback;
    for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
      if (cause instanceof AgentException execution) {
        return execution.getSafeErrorCode();
      }
      if (cause instanceof BusinessException business
          && business.getErrorCode() == ErrorCode.EMAIL_DRAFT_GENERATION_FAILED) {
        code = EMAIL_DRAFT_GENERATION_FAILED;
      }
      if (cause instanceof OpenAIIoException) {
        return AI_REQUEST_FAILED;
      }
      if (cause instanceof OpenAIServiceException service) {
        int status = service.statusCode();
        if (status == 408 || status == 409 || status == 429 || status >= 500) {
          return AI_REQUEST_FAILED;
        }
      }
    }
    return code;
  }
}
