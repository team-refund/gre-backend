package com.teamrefund.gre.service.cases;

import com.teamrefund.gre.dao.cases.CaseDao;
import com.teamrefund.gre.dao.gmail.GmailMessageDao;
import com.teamrefund.gre.dto.query.gmail.GmailMessageSearchResult;
import com.teamrefund.gre.entity.cases.Case;
import com.teamrefund.gre.entity.orchestrator.OrchestratorRun;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.exception.ErrorCode;
import com.teamrefund.gre.service.auth.ActiveUserService;
import com.teamrefund.gre.service.gmail.GmailMessageService;
import com.teamrefund.gre.service.gmail.GmailThreadService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** Gmail 조회를 마친 뒤 저장된 회신을 기존 Run 접수 흐름으로 전달합니다. */
@Service
@RequiredArgsConstructor
public class CaseReplySyncService {
  private final ActiveUserService users;
  private final CaseDao cases;
  private final GmailMessageDao messages;
  private final GmailThreadService gmail;
  private final CaseLifecycleService lifecycle;
  private final GmailMessageService gmailMessages;

  public OrchestratorRun check(String loginId, long caseId) {
    var item = requireCaseAwaitingReply(loginId, caseId);
    var outbound = messages.findLatestOutbound(caseId);
    if (outbound == null) {
      return null;
    }
    var threadId = outbound.getGmailThreadId();
    gmail.save(loginId, caseId, item.getMerchantEmail(), threadId);
    var messageId = messages.findLatestUnqueuedReplyMessageId(caseId, outbound.getMessageId());
    if (messageId == null) {
      gmail.saveReplyFromAnotherThread(
          loginId,
          caseId,
          item.getMerchantEmail(),
          item.getOrderNumber(),
          threadId,
          outbound.getSentOrReceivedAt());
      messageId = messages.findLatestUnqueuedReplyMessageId(caseId, outbound.getMessageId());
    }
    return messageId == null ? null : lifecycle.analyzeReply(loginId, caseId, messageId);
  }

  public GmailMessageSearchResult listCandidates(String loginId, long caseId, String pageToken) {
    var item = requireCaseAwaitingReply(loginId, caseId);
    var outbound = messages.findLatestOutbound(caseId);
    var sentAt = outbound == null ? null : outbound.getSentOrReceivedAt();
    var candidates = gmailMessages.searchReplyMetadata(loginId, item.getMerchantEmail(), pageToken);
    if (sentAt == null) {
      return candidates;
    }

    var eligible =
        candidates.getMessages().stream()
            .filter(
                message ->
                    message.getReceivedAt() != null && message.getReceivedAt().isAfter(sentAt))
            .toList();
    return new GmailMessageSearchResult(eligible, candidates.getNextPageToken());
  }

  public OrchestratorRun analyzeSelectedThread(
      String loginId, long caseId, String threadId, String gmailMessageId) {
    var item = requireCaseAwaitingReply(loginId, caseId);
    var outbound = messages.findLatestOutbound(caseId);
    var sentAt = outbound == null ? null : outbound.getSentOrReceivedAt();
    gmail.saveSelectedReply(
        loginId, caseId, item.getMerchantEmail(), threadId, gmailMessageId, sentAt);
    var messageId =
        messages.findSellerMessageId(
            caseId, threadId, item.getMerchantEmail(), sentAt, gmailMessageId);
    if (messageId == null) {
      throw new BusinessException(ErrorCode.CASE_EMAIL_MESSAGE_NOT_FOUND);
    }
    return lifecycle.analyzeSelectedReply(loginId, caseId, messageId);
  }

  private Case requireCaseAwaitingReply(String loginId, long caseId) {
    var item = cases.findByIdAndUserId(caseId, users.requireActiveUserId(loginId));
    if (item == null) {
      throw new BusinessException(ErrorCode.CASE_NOT_FOUND);
    }
    if (!"IN_PROGRESS".equals(item.getCasesStatus())) {
      throw new BusinessException(ErrorCode.CASE_LIFECYCLE_CONFLICT);
    }
    return item;
  }
}
