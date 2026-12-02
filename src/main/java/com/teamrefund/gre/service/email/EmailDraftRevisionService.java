package com.teamrefund.gre.service.email;

import com.teamrefund.gre.ai.EmailDraftAgent;
import com.teamrefund.gre.ai.email.EmailDraftRequest;
import com.teamrefund.gre.ai.email.EmailDraftResult;
import com.teamrefund.gre.ai.orchestrator.AgentExecutionContext;
import com.teamrefund.gre.ai.orchestrator.CaseContext;
import com.teamrefund.gre.dao.cases.CaseDao;
import com.teamrefund.gre.dao.cases.CaseInteractionDao;
import com.teamrefund.gre.dao.cases.CaseStatusHistoryDao;
import com.teamrefund.gre.dto.query.email.EmailDraftDetailResult;
import com.teamrefund.gre.dto.request.email.EmailDraftRevisionRequest;
import com.teamrefund.gre.entity.email.EmailDraftStatus;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.exception.ErrorCode;
import com.teamrefund.gre.service.auth.ActiveUserService;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

@Service
@RequiredArgsConstructor
public class EmailDraftRevisionService {
  private static final String REQUIREMENT_TRIGGER_PREFIX = "requirement:";

  private final EmailDraftQueryService draftQueryService;
  private final ActiveUserService activeUserService;
  private final CaseDao caseDao;
  private final CaseInteractionDao caseInteractionDao;
  private final CaseStatusHistoryDao caseStatusHistoryDao;
  private final EmailDraftAgent emailAgent;
  private final EmailDraftMessageService messageService;

  /** 초안 수정안을 생성하고 사용자 요청과 AI 답변을 대화 이력에 기록합니다. */
  @Transactional(propagation = Propagation.NEVER)
  public RevisionResult reviseDraft(
      String loginId, long draftId, EmailDraftRevisionRequest request) {
    var details = draftQueryService.getDraft(loginId, draftId);
    if (details.getDraft().getStatus() != EmailDraftStatus.DRAFT) {
      throw new BusinessException(ErrorCode.INVALID_CASE_STATE);
    }

    var draftContext = buildDraftContext(loginId, details, request.getLanguage());
    var revisedDraft =
        emailAgent.revise(
            draftContext,
            request.getCurrentSubject(),
            request.getCurrentBody(),
            request.getInstructions());

    String summary = revisedDraft.getSummary();
    String reply = StringUtils.hasText(summary) ? summary : "이메일 수정안을 생성했습니다.";
    long assistantMessageId =
        messageService.saveExchange(loginId, draftId, request.getInstructions(), reply);
    return new RevisionResult(assistantMessageId, revisedDraft);
  }

  // 저장된 사건 정보와 초안 메타데이터로 AI 수정에 필요한 맥락을 구성합니다.
  private EmailDraftRequest buildDraftContext(
      String loginId, EmailDraftDetailResult details, String language) {
    var draft = details.getDraft();
    var userId = activeUserService.requireActiveUserId(loginId);
    var refundCase = caseDao.findByIdAndUserId(draft.getCaseId(), userId);
    if (refundCase == null) {
      throw new BusinessException(ErrorCode.CASE_NOT_FOUND);
    }
    var requirement =
        caseInteractionDao.findLatestRequirement(refundCase.getId(), REQUIREMENT_TRIGGER_PREFIX);
    if (requirement == null) {
      requirement = caseStatusHistoryDao.findRegistrationPrompt(refundCase.getId());
    }
    var caseContext =
        new CaseContext(
            refundCase.getId(),
            refundCase.getCasesStatus(),
            refundCase.getCaseType(),
            refundCase.getMerchantName(),
            refundCase.getPurchaseSite(),
            refundCase.getOrderNumber(),
            refundCase.getPurchaseDate(),
            (long) refundCase.getPaymentAmount(),
            requirement,
            List.of(),
            details.getAttachmentEvidenceIds(),
            List.of());
    return new EmailDraftRequest(
        new AgentExecutionContext(null, refundCase.getId(), "email-draft-revision", null),
        caseContext,
        null,
        null,
        draft.getPurpose(),
        draft.getRecipientEmail(),
        language,
        details.getAttachmentEvidenceIds());
  }

  @Value
  public static class RevisionResult {
    long assistantMessageId;
    EmailDraftResult draft;
  }
}
