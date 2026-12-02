package com.teamrefund.gre.service.email;

import com.teamrefund.gre.dao.email.EmailDraftDao;
import com.teamrefund.gre.dao.gmail.CaseEmailDao;
import com.teamrefund.gre.dto.query.email.EmailDraftDetailResult;
import com.teamrefund.gre.dto.query.email.EmailDraftRow;
import com.teamrefund.gre.dto.query.email.EmailSendAttempt;
import com.teamrefund.gre.dto.query.gmail.GmailReplyTarget;
import com.teamrefund.gre.entity.gmail.GmailConnectionStatus;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.exception.ErrorCode;
import com.teamrefund.gre.service.gmail.GmailConnectionService;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class EmailDraftQueryService {
  private static final int REPLY_THREAD_PAGE_SIZE = 10;
  private final EmailDraftDao emailDraftDao;
  private final CaseEmailDao caseEmails;
  private final GmailConnectionService connections;

  public EmailDraftDetailResult getDraft(String loginId, long draftId) {
    var draft = requireOwnedDraft(loginId, draftId);
    return new EmailDraftDetailResult(
        draft,
        emailDraftDao.findAttachmentEvidenceIds(draftId),
        emailDraftDao.findCaseEvidences(draft.getCaseId()));
  }

  public EmailSendAttempt getSendAttempt(String loginId, long draftId) {
    validateDraftId(draftId);
    if (!emailDraftDao.existsOwnedDraft(draftId, loginId)) {
      throw new BusinessException(ErrorCode.EMAIL_DRAFT_NOT_FOUND);
    }
    return emailDraftDao.findAttempt(draftId);
  }

  public ReplyThreadPage listReplyThreads(String loginId, long draftId, int page) {
    if (page < 0) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
    var draft = requireOwnedDraft(loginId, draftId);
    var connection = connections.getConnection(loginId);
    if (connection.getStatus() != GmailConnectionStatus.CONNECTED || connection.getId() == null) {
      return new ReplyThreadPage(List.of(), false);
    }
    var items =
        caseEmails.findReplyTargets(
            draft.getCaseId(),
            connection.getId(),
            draft.getRecipientEmail(),
            null,
            REPLY_THREAD_PAGE_SIZE + 1,
            (long) page * REPLY_THREAD_PAGE_SIZE);
    return new ReplyThreadPage(
        items.stream().limit(REPLY_THREAD_PAGE_SIZE).toList(),
        items.size() > REPLY_THREAD_PAGE_SIZE);
  }

  public record ReplyThreadPage(List<GmailReplyTarget> items, boolean hasNext) {}

  private EmailDraftRow requireOwnedDraft(String loginId, long draftId) {
    validateDraftId(draftId);
    var draft = emailDraftDao.findOwnedDraft(draftId, loginId);
    if (draft == null) {
      throw new BusinessException(ErrorCode.EMAIL_DRAFT_NOT_FOUND);
    }
    return draft;
  }

  private void validateDraftId(long draftId) {
    if (draftId <= 0) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
  }
}
