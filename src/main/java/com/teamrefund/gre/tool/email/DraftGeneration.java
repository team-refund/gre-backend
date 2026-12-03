package com.teamrefund.gre.tool.email;

import com.teamrefund.gre.ai.email.EmailDraftRequest;
import com.teamrefund.gre.ai.email.EmailDraftResult;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.exception.ErrorCode;
import java.util.Map;
import lombok.Data;

/** 초안 생성 요청 한 건의 입력과 결과를 도구 호출 사이에 전달합니다. */
@Data
public final class DraftGeneration {
  static final String CONTEXT_KEY = "draftGeneration";

  private final EmailDraftRequest request;

  private EmailDraftResult result;

  public DraftGeneration(EmailDraftRequest request) {
    if (request == null
        || request.getCaseContext() == null
        || request.getExecutionContext() == null
        || request.getExecutionContext().getCaseId() == null) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
    this.request = request;
  }

  public Map<String, Object> context() {
    return Map.of(CONTEXT_KEY, this);
  }
}
