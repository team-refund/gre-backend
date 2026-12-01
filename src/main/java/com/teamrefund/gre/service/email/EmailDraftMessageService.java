package com.teamrefund.gre.service.email;

import com.teamrefund.gre.dao.email.EmailDraftDao;
import com.teamrefund.gre.dao.email.EmailDraftMessageDao;
import com.teamrefund.gre.entity.email.EmailDraftMessage;
import com.teamrefund.gre.entity.email.EmailDraftStatus;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.exception.ErrorCode;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class EmailDraftMessageService {
  private final EmailDraftDao drafts;
  private final EmailDraftMessageDao messages;

  @Transactional(readOnly = true)
  public List<EmailDraftMessage> listMessages(String loginId, long draftId) {
    if (draftId <= 0) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
    if (!drafts.existsOwnedDraft(draftId, loginId)) {
      throw new BusinessException(ErrorCode.EMAIL_DRAFT_NOT_FOUND);
    }
    return messages.findByDraftId(draftId);
  }

  @Transactional
  public long saveExchange(String loginId, long draftId, String instructions, String reply) {
    var draft = drafts.lockOwnedDraft(draftId, loginId);
    if (draft == null) {
      throw new BusinessException(ErrorCode.EMAIL_DRAFT_NOT_FOUND);
    }
    if (draft.getStatus() != EmailDraftStatus.DRAFT) {
      throw new BusinessException(ErrorCode.INVALID_CASE_STATE);
    }
    insertMessage(draftId, "USER", instructions);
    return insertMessage(draftId, "ASSISTANT", reply);
  }

  private long insertMessage(long draftId, String role, String content) {
    var message = new EmailDraftMessage();
    message.setEmailDraftId(draftId);
    message.setRole(role);
    message.setContent(content);
    if (messages.insert(message) != 1 || message.getId() == null) {
      throw new IllegalStateException("이메일 초안 대화를 저장하지 못했습니다.");
    }
    return message.getId();
  }
}
