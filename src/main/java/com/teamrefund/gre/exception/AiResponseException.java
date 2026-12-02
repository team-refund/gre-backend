package com.teamrefund.gre.exception;

/** 모델이 반환한 형식·판단 규칙 오류입니다. 새 실행에서 다시 생성할 수 있습니다. */
public class AiResponseException extends IllegalArgumentException {
  public AiResponseException(String message) {
    super(message);
  }
}
