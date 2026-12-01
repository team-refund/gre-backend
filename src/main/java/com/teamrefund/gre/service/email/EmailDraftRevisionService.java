package com.teamrefund.gre.service.email;

import com.teamrefund.gre.ai.EmailDraftAgent;
import com.teamrefund.gre.ai.email.EmailDraftRequest;
import com.teamrefund.gre.ai.email.EmailDraftResult;
import com.teamrefund.gre.entity.email.EmailDraftStatus;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.exception.ErrorCode;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class EmailDraftRevisionService {
  private final EmailDraftAgent emailAgent;
  private final EmailDraftQueryService draftQueryService;

  /** 저장된 제목과 본문에 사용자 수정 지시를 반영합니다. */
  public EmailDraftResult reviseDraft(
      String loginId, long draftId, EmailDraftRequest context, String instructions) {
    var details = draftQueryService.getDraft(loginId, draftId);
    var draft = details.getDraft();
    if (draft.getStatus() != EmailDraftStatus.DRAFT) {
      throw new BusinessException(ErrorCode.INVALID_CASE_STATE);
    }
    if (context == null
        || context.getExecutionContext() == null
        || context.getCaseContext() == null
        || !Objects.equals(context.getExecutionContext().getCaseId(), draft.getCaseId())
        || !Objects.equals(context.getCaseContext().getCaseId(), draft.getCaseId())) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }

    var request =
        new EmailDraftRequest(
            context.getExecutionContext(),
            context.getCaseContext(),
            context.getCaseAnalysisResult(),
            context.getPolicyReviewResult(),
            draft.getPurpose(),
            draft.getRecipientEmail(),
            context.getLanguage(),
            details.getAttachmentEvidenceIds());
    return emailAgent.revise(request, draft.getSubject(), draft.getBody(), instructions);
  }
}
