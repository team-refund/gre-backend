package com.teamrefund.gre.service.cases;

import com.teamrefund.gre.ai.email.EmailDraftResult;
import com.teamrefund.gre.ai.orchestrator.AgentResultStatus;
import com.teamrefund.gre.dao.cases.CaseDao;
import com.teamrefund.gre.dao.cases.CaseStatusHistoryDao;
import com.teamrefund.gre.dao.gmail.GmailMessageDao;
import com.teamrefund.gre.dao.orchestrator.OrchestratorRunDao;
import com.teamrefund.gre.entity.cases.Case;
import com.teamrefund.gre.entity.orchestrator.OrchestratorRun;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.exception.ErrorCode;
import com.teamrefund.gre.service.auth.ActiveUserService;
import com.teamrefund.gre.service.email.EmailDraftTransactionService;
import com.teamrefund.gre.service.orchestrator.run.OrchestratorRunService;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class CaseLifecycleService {
  public static final String EMAIL_RECEIVED = "EMAIL_RECEIVED";

  private final ActiveUserService users;
  private final CaseDao cases;
  private final CaseStatusHistoryDao histories;
  private final GmailMessageDao messages;
  private final OrchestratorRunDao runDao;
  private final OrchestratorRunService runs;
  private final EmailDraftTransactionService emailDrafts;

  @Transactional(readOnly = true)
  public RunPage listRuns(String loginId, long caseId, int page, int size) {
    long userId = users.requireActiveUserId(loginId);
    if (cases.findByIdAndUserId(caseId, userId) == null) {
      throw new BusinessException(ErrorCode.CASE_NOT_FOUND);
    }
    return new RunPage(
        runDao.findPageByCaseId(caseId, size, (long) page * size), runDao.countByCaseId(caseId));
  }

  @Transactional
  public OrchestratorRun analyzeReply(String loginId, long caseId, long messageId) {
    return analyzeReply(loginId, caseId, messageId, false);
  }

  @Transactional
  public OrchestratorRun analyzeSelectedReply(String loginId, long caseId, long messageId) {
    return analyzeReply(loginId, caseId, messageId, true);
  }

  private OrchestratorRun analyzeReply(
      String loginId, long caseId, long messageId, boolean manual) {
    var item = lockCase(loginId, caseId);
    var message = messages.findByCaseIdAndMessageId(caseId, messageId);
    if (message == null || !"INBOUND".equals(message.getDirection())) {
      throw new BusinessException(ErrorCode.CASE_EMAIL_MESSAGE_NOT_FOUND);
    }
    var key = Long.toString(messageId);
    var existing = runs.findByTrigger(caseId, EMAIL_RECEIVED, key);
    if (existing != null && !manual) {
      return existing;
    }

    if (manual && "ANALYZING".equals(item.getCasesStatus())) {
      var latest = runDao.findLatestByCaseId(caseId);
      if (latest != null
          && EMAIL_RECEIVED.equals(latest.getTriggerType())
          && Set.of("PENDING", "PROCESSING").contains(latest.getOrchestratorRunsStatus())
          && latest.getTriggerKey() != null
          && (key.equals(latest.getTriggerKey()) || latest.getTriggerKey().startsWith(key + ":"))) {
        return latest;
      }
    }

    if (!"IN_PROGRESS".equals(item.getCasesStatus())
        && !(manual && "WAITING_REFUND".equals(item.getCasesStatus()))) {
      throw new BusinessException(ErrorCode.CASE_LIFECYCLE_CONFLICT);
    }
    if (existing != null) {
      key += ":" + UUID.randomUUID();
    }
    var run = runs.enqueue(caseId, EMAIL_RECEIVED, key);
    if (run == null) {
      throw new BusinessException(ErrorCode.CASE_LIFECYCLE_CONFLICT);
    }
    transition(item, "ANALYZING", "판매자 회신 분석을 요청했습니다.");
    return run;
  }

  @Transactional
  public Case confirmRefund(String loginId, long caseId, boolean refunded) {
    var item = lockCase(loginId, caseId);
    if (refunded && Set.of("RESOLVED", "CLOSED").contains(item.getCasesStatus())) {
      return item;
    }
    if (!Set.of("IN_PROGRESS", "WAITING_REFUND").contains(item.getCasesStatus())) {
      throw new BusinessException(ErrorCode.CASE_LIFECYCLE_CONFLICT);
    }
    if (refunded) {
      transition(item, "RESOLVED", "사용자가 환불 완료를 확인했습니다.");
    } else {
      saveHistory(caseId, item.getCasesStatus(), "사용자가 아직 환불받지 못했다고 확인했습니다.");
      createRefundFollowUpDraft(item);
      transition(item, "WAITING_APPROVAL", "환불 확인 메일 초안을 작성했습니다. 사용자 승인을 기다립니다.");
    }
    return item;
  }

  private void createRefundFollowUpDraft(Case item) {
    String orderNumber = item.getOrderNumber();
    String orderReference =
        orderNumber == null || orderNumber.isBlank() ? "my order" : "order " + orderNumber.strip();
    String body =
        """
        Hello,

        I am following up on the refund for %s. I have not received it yet.
        Could you please confirm the refund status and let me know when I should expect it?

        Thank you.
        """
            .formatted(orderReference);
    emailDrafts.saveGeneratedDraft(
        new EmailDraftResult(
            item.getId(),
            AgentResultStatus.COMPLETED,
            "FOLLOW_UP",
            item.getMerchantEmail(),
            "Follow-up on refund status",
            body,
            List.of(),
            null,
            List.of(),
            null));
  }

  @Transactional
  public Case closeCase(String loginId, long caseId) {
    var item = lockCase(loginId, caseId);
    if ("CLOSED".equals(item.getCasesStatus())) {
      return item;
    }
    if (!"RESOLVED".equals(item.getCasesStatus())) {
      throw new BusinessException(ErrorCode.CASE_LIFECYCLE_CONFLICT);
    }
    transition(item, "CLOSED", "환불이 확인된 사건을 종료했습니다.");
    return item;
  }

  private Case lockCase(String loginId, long caseId) {
    var item = cases.lockByIdAndUserId(caseId, users.requireActiveUserId(loginId));
    if (item == null) {
      throw new BusinessException(ErrorCode.CASE_NOT_FOUND);
    }
    return item;
  }

  private void transition(Case item, String status, String description) {
    if (cases.updateStatus(item.getId(), item.getUserId(), status) != 1) {
      throw new BusinessException(ErrorCode.CASE_LIFECYCLE_CONFLICT);
    }
    saveHistory(item.getId(), status, description);
    item.setCasesStatus(status);
  }

  private void saveHistory(long caseId, String status, String description) {
    if (histories.insertHistory(caseId, status, description) != 1) {
      throw new IllegalStateException("Case lifecycle history was not saved");
    }
  }

  public record RunPage(List<OrchestratorRun> items, long total) {}
}
