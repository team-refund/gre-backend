package com.teamrefund.gre.service.email;

import com.teamrefund.gre.ai.email.EmailDraftResult;
import com.teamrefund.gre.ai.orchestrator.AgentResultStatus;
import com.teamrefund.gre.dao.cases.CaseDao;
import com.teamrefund.gre.dao.cases.CaseStatusHistoryDao;
import com.teamrefund.gre.dao.email.EmailDraftDao;
import com.teamrefund.gre.dao.email.EmailSendAttemptDao;
import com.teamrefund.gre.dao.gmail.CaseEmailDao;
import com.teamrefund.gre.dto.query.email.EmailDraftDetailResult;
import com.teamrefund.gre.dto.query.email.EmailDraftRow;
import com.teamrefund.gre.dto.query.email.EmailDraftSummary;
import com.teamrefund.gre.dto.query.email.EmailSendAttempt;
import com.teamrefund.gre.dto.query.gmail.GmailReplyTarget;
import com.teamrefund.gre.dto.query.gmail.GmailThreadMessage;
import com.teamrefund.gre.dto.request.email.EmailDraftContentRequest;
import com.teamrefund.gre.entity.email.EmailDraft;
import com.teamrefund.gre.entity.email.EmailDraftStatus;
import com.teamrefund.gre.entity.email.EmailSendStatus;
import com.teamrefund.gre.entity.gmail.GmailConnection;
import com.teamrefund.gre.entity.gmail.GmailConnectionStatus;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.exception.ErrorCode;
import com.teamrefund.gre.service.gmail.GmailConnectionService;
import com.teamrefund.gre.service.gmail.GmailSendService.SentMessage;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

@Service
@RequiredArgsConstructor
public class EmailDraftTransactionService {
  private final EmailDraftDao drafts;
  private final EmailSendAttemptDao sendAttempts;
  private final CaseEmailDao caseEmails;
  private final GmailConnectionService connections;
  private final CaseDao cases;
  private final CaseStatusHistoryDao histories;

  private static final String WAITING_APPROVAL = "WAITING_APPROVAL";
  private static final String WAITING_SEND = "WAITING_SEND";
  private static final String IN_PROGRESS = "IN_PROGRESS";

  /** 생성된 최초 초안과 첨부를 함께 저장하고 초안 ID를 반환합니다. */
  @Transactional
  public long saveGeneratedDraft(EmailDraftResult result) {
    if (result == null
        || result.getStatus() != AgentResultStatus.COMPLETED
        || result.isClarificationRequired()
        || result.getCaseId() == null
        || result.getCaseId() <= 0
        || !StringUtils.hasText(result.getPurpose())
        || !StringUtils.hasText(result.getRecipientEmail())
        || !StringUtils.hasText(result.getSubject())
        || !StringUtils.hasText(result.getBody())) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }

    var draft = new EmailDraft();
    draft.setCaseId(result.getCaseId());
    draft.setPurpose(result.getPurpose());
    draft.setRecipientEmail(result.getRecipientEmail());
    draft.setSubject(result.getSubject());
    draft.setBody(result.getBody());
    if (drafts.insert(draft) != 1 || draft.getId() == null) {
      throw new IllegalStateException("이메일 초안 ID를 생성하지 못했습니다.");
    }
    if (result.getAttachmentEvidenceIds() != null) {
      addAttachments(draft.getId(), draft.getCaseId(), result.getAttachmentEvidenceIds());
    }
    return draft.getId();
  }

  @Transactional(readOnly = true)
  public boolean hasLatestDraftAwaitingApproval(long caseId) {
    return drafts.findSummariesByCaseId(caseId).stream()
        .max(Comparator.comparingLong(EmailDraftSummary::getId))
        .filter(draft -> EmailDraftStatus.DRAFT.name().equals(draft.getStatus()))
        .isPresent();
  }

  /** 초안 행을 잠그고 사용자가 확인한 내용과 승인 상태를 함께 저장합니다. */
  @Transactional
  public Instant approveDraft(String loginId, long draftId, EmailDraftContentRequest request) {
    var draft = requireOwnedDraft(loginId, draftId);
    if (draft.getStatus() != EmailDraftStatus.DRAFT) {
      throw new BusinessException(ErrorCode.INVALID_CASE_STATE);
    }
    applyContent(draft, request);
    updateAttachments(draft, request == null ? null : request.getAttachmentEvidenceIds());
    var approvedAt =
        drafts.updateDraft(draftId, draft.getRecipientEmail(), draft.getSubject(), draft.getBody());
    if (approvedAt == null) {
      throw new BusinessException(ErrorCode.INVALID_CASE_STATE);
    }
    transitionCase(draft, WAITING_APPROVAL, WAITING_SEND, "이메일 초안이 승인되어 발송을 기다리고 있습니다.");
    return approvedAt;
  }

  /** 발송 시도가 없는 승인 초안을 편집 상태로 되돌립니다. */
  @Transactional
  public EmailDraftDetailResult reopenDraft(String loginId, long draftId) {
    var draft = requireOwnedDraft(loginId, draftId);
    if (draft.getStatus() != EmailDraftStatus.FINALIZED || drafts.findAttempt(draftId) != null) {
      throw new BusinessException(ErrorCode.INVALID_CASE_STATE);
    }
    drafts.updateDraftStatus(draftId, EmailDraftStatus.DRAFT);
    transitionCase(draft, WAITING_SEND, WAITING_APPROVAL, "이메일 승인이 취소되어 다시 승인을 기다리고 있습니다.");
    return loadDraftDetail(loginId, draftId);
  }

  @Transactional
  public EmailDraftDetailResult updateDraft(
      String loginId, long draftId, EmailDraftContentRequest request) {
    if (draftId <= 0) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
    var draft = requireOwnedDraft(loginId, draftId);
    applyContent(draft, request);
    var content = new EmailDraft();
    content.setId(draftId);
    content.setRecipientEmail(draft.getRecipientEmail());
    content.setSubject(draft.getSubject());
    content.setBody(draft.getBody());
    if (drafts.updateContent(content) != 1) {
      throw new BusinessException(ErrorCode.INVALID_CASE_STATE);
    }
    updateAttachments(draft, request.getAttachmentEvidenceIds());
    if (draft.getStatus() == EmailDraftStatus.FINALIZED) {
      transitionCase(draft, WAITING_SEND, WAITING_APPROVAL, "이메일 초안이 수정되어 다시 승인을 기다리고 있습니다.");
    }
    return loadDraftDetail(loginId, draftId);
  }

  private EmailDraftDetailResult loadDraftDetail(String loginId, long draftId) {
    var draft = drafts.findOwnedDraft(draftId, loginId);
    return new EmailDraftDetailResult(
        draft,
        drafts.findAttachmentEvidenceIds(draftId),
        drafts.findCaseEvidences(draft.getCaseId()));
  }

  private void applyContent(EmailDraftRow draft, EmailDraftContentRequest request) {
    if (request != null) {
      draft.setRecipientEmail(request.getTo());
      draft.setSubject(request.getSubject());
      draft.setBody(request.getBody());
    }
    validateContent(draft);
  }

  private void updateAttachments(EmailDraftRow draft, List<Long> evidenceIds) {
    if (evidenceIds == null) {
      return;
    }
    drafts.deleteAttachments(draft.getId());
    addAttachments(draft.getId(), draft.getCaseId(), evidenceIds);
  }

  private void addAttachments(long draftId, long caseId, List<Long> evidenceIds) {
    for (var evidenceId : evidenceIds.stream().distinct().toList()) {
      if (evidenceId == null || drafts.addAttachment(draftId, caseId, evidenceId) != 1) {
        throw new BusinessException(ErrorCode.INVALID_REQUEST);
      }
    }
  }

  /** 승인된 초안의 첫 발송 또는 지정한 실패 시도의 재발송을 선점합니다. */
  @Transactional
  public SendClaim claimSend(
      String loginId,
      long draftId,
      String requestKey,
      String replyThreadId,
      Integer retryAttemptCount) {
    var caseStatus = lockOwnedCaseStatus(loginId, draftId);
    var draft = requireLockedDraft(loginId, draftId);
    var existing = drafts.findAttempt(draftId);
    if (existing != null
        && (existing.getStatus() != EmailSendStatus.FAILED
            || retryAttemptCount == null
            || existing.getAttemptCount() != retryAttemptCount)) {
      return new SendClaim(existing, null, null, List.of());
    }
    if (existing == null && retryAttemptCount != null) {
      throw new BusinessException(ErrorCode.INVALID_CASE_STATE);
    }
    if (draft.getStatus() != EmailDraftStatus.FINALIZED) {
      throw new BusinessException(ErrorCode.INVALID_CASE_STATE);
    }
    if (Set.of("ANALYZING", "RESOLVED", "CLOSED").contains(caseStatus)
        || drafts.hasActiveRun(draft.getCaseId())) {
      throw new BusinessException(ErrorCode.INVALID_CASE_STATE);
    }
    validateContent(draft);

    var connection = connections.getConnection(loginId);
    if (connection.getStatus() == GmailConnectionStatus.REAUTH_REQUIRED) {
      throw new BusinessException(ErrorCode.GMAIL_REAUTH_REQUIRED);
    }
    if (connection.getStatus() != GmailConnectionStatus.CONNECTED
        || connection.getId() == null
        || connection.getGoogleEmail() == null) {
      throw new BusinessException(ErrorCode.GMAIL_NOT_CONNECTED);
    }
    var targetThreadId =
        replyThreadId != null || existing == null ? replyThreadId : existing.getGmailThreadId();
    GmailReplyTarget replyTarget = null;
    if (targetThreadId != null) {
      var matches =
          caseEmails.findReplyTargets(
              draft.getCaseId(),
              connection.getId(),
              draft.getRecipientEmail(),
              targetThreadId,
              1,
              0);
      if (matches.isEmpty()) {
        throw new BusinessException(ErrorCode.INVALID_REQUEST);
      }
      replyTarget = matches.getFirst();
    }
    int reserved;
    if (existing == null) {
      var key = requestKey == null ? UUID.randomUUID().toString() : requestKey;
      var messageId = "<" + UUID.randomUUID() + "@mail.gre.invalid>";
      reserved = drafts.insertSendAttempt(draftId, connection.getId(), key, messageId);
    } else {
      reserved =
          sendAttempts.reserveRetry(existing.getAttemptId(), retryAttemptCount, connection.getId());
    }
    if (reserved != 1) {
      throw new BusinessException(ErrorCode.INVALID_CASE_STATE);
    }
    return new SendClaim(
        drafts.findAttempt(draftId),
        draft,
        connection,
        drafts.findAttachments(draftId),
        replyTarget);
  }

  /** 발송 시도와 초안을 SENT로 갱신하고 사건 메일을 기록합니다. */
  @Transactional
  public EmailSendAttempt recordSent(SendClaim claim, SentMessage sent) {
    var draft = claim.draft();
    var item = cases.findById(draft.getCaseId());
    if (item == null || cases.lockByIdAndUserId(item.getId(), item.getUserId()) == null) {
      throw new BusinessException(ErrorCode.CASE_NOT_FOUND);
    }
    updateSendAttempt(
        claim.attempt().getAttemptId(),
        EmailSendStatus.SENT,
        sent.messageId(),
        sent.threadId(),
        null);
    drafts.updateDraftStatus(draft.getId(), EmailDraftStatus.SENT);
    saveSentCaseMessage(claim, sent);
    var sentNote = "판매자에게 이메일을 보냈습니다.";
    if (!transitionCase(draft, WAITING_SEND, IN_PROGRESS, sentNote)) {
      // 이전 버전에서 승인된 초안의 사건 상태는 아직 승인 대기일 수 있습니다.
      transitionCase(draft, WAITING_APPROVAL, IN_PROGRESS, sentNote);
    }
    return drafts.findAttempt(draft.getId());
  }

  private boolean transitionCase(
      EmailDraftRow draft, String expectedStatus, String nextStatus, String description) {
    if (cases.updateStatusForLatestDraft(
            draft.getCaseId(), draft.getId(), expectedStatus, nextStatus)
        == 0) {
      return false;
    }
    if (histories.insertHistory(draft.getCaseId(), nextStatus, description) != 1) {
      throw new IllegalStateException("Email case status history was not saved");
    }
    return true;
  }

  /** 발송 실패와 결과 미확인을 구분해 기록합니다. */
  @Transactional
  public EmailSendAttempt recordSendFailure(SendClaim claim, ErrorCode failure) {
    var status =
        failure == ErrorCode.EMAIL_SEND_UNCONFIRMED
            ? EmailSendStatus.UNKNOWN
            : EmailSendStatus.FAILED;
    var replyThreadId = claim.replyTarget() == null ? null : claim.replyTarget().threadId();
    updateSendAttempt(
        claim.attempt().getAttemptId(), status, null, replyThreadId, failure.getCode());
    return drafts.findAttempt(claim.draft().getId());
  }

  /** SENDING 상태인 발송 시도에만 결과를 반영합니다. */
  private void updateSendAttempt(
      long attemptId,
      EmailSendStatus status,
      String gmailMessageId,
      String gmailThreadId,
      String errorCode) {
    if (drafts.updateAttempt(attemptId, status, gmailMessageId, gmailThreadId, errorCode) != 1) {
      throw new BusinessException(ErrorCode.INVALID_CASE_STATE);
    }
  }

  /** 발송 메시지를 해당 사건의 Gmail 스레드 이력에 추가합니다. */
  private void saveSentCaseMessage(SendClaim claim, SentMessage sent) {
    var draft = claim.draft();
    var connection = claim.connection();
    var caseThreadId =
        caseEmails.upsertCaseThread(draft.getCaseId(), connection.getId(), sent.threadId());
    caseEmails.insertMessage(
        caseThreadId,
        new GmailThreadMessage(
            sent.messageId(),
            connection.getGoogleEmail(),
            draft.getRecipientEmail(),
            sent.replySubject() == null ? draft.getSubject() : sent.replySubject(),
            draft.getBody(),
            "OUTBOUND",
            Instant.now()));
  }

  /** 현재 사용자가 소유한 초안 행을 조회해 잠급니다. */
  private EmailDraftRow requireOwnedDraft(String loginId, long draftId) {
    lockOwnedCaseStatus(loginId, draftId);
    return requireLockedDraft(loginId, draftId);
  }

  private String lockOwnedCaseStatus(String loginId, long draftId) {
    var status = drafts.lockOwnedCaseStatusForDraft(draftId, loginId);
    if (status == null) {
      throw new BusinessException(ErrorCode.EMAIL_DRAFT_NOT_FOUND);
    }
    return status;
  }

  private EmailDraftRow requireLockedDraft(String loginId, long draftId) {
    var draft = drafts.lockOwnedDraft(draftId, loginId);
    if (draft == null) {
      throw new BusinessException(ErrorCode.EMAIL_DRAFT_NOT_FOUND);
    }
    return draft;
  }

  /** 수신자, 제목, 본문이 채워졌는지 확인합니다. */
  private void validateContent(EmailDraftRow draft) {
    if (draft.getRecipientEmail() == null
        || draft.getRecipientEmail().isBlank()
        || draft.getSubject().isBlank()
        || draft.getBody().isBlank()) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
  }

  public record SendClaim(
      EmailSendAttempt attempt,
      EmailDraftRow draft,
      GmailConnection connection,
      List<EmailDraftRow.Attachment> attachments,
      GmailReplyTarget replyTarget) {
    public SendClaim(
        EmailSendAttempt attempt,
        EmailDraftRow draft,
        GmailConnection connection,
        List<EmailDraftRow.Attachment> attachments) {
      this(attempt, draft, connection, attachments, null);
    }

    /** 이 요청이 새 발송을 선점했는지 확인합니다. */
    boolean shouldSend() {
      return draft != null;
    }
  }
}
