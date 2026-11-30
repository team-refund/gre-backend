package com.teamrefund.gre.service.analysis;

import com.teamrefund.gre.ai.analysis.CaseAnalysisRequest;
import com.teamrefund.gre.ai.analysis.CaseAnalysisSource;
import com.teamrefund.gre.ai.analysis.CaseAnalysisSource.AnswerSource;
import com.teamrefund.gre.ai.analysis.CaseAnalysisSource.EvidenceSource;
import com.teamrefund.gre.ai.orchestrator.CaseContext;
import com.teamrefund.gre.dao.cases.CaseDao;
import com.teamrefund.gre.dao.cases.CaseEvidenceDao;
import com.teamrefund.gre.dao.cases.CaseInteractionDao;
import com.teamrefund.gre.dao.cases.CaseStatusHistoryDao;
import com.teamrefund.gre.dao.gmail.GmailMessageDao;
import com.teamrefund.gre.dao.orchestrator.OrchestratorRunDao;
import com.teamrefund.gre.dto.query.gmail.CaseEmailMessageResult;
import com.teamrefund.gre.entity.cases.Case;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.exception.ErrorCode;
import com.teamrefund.gre.service.auth.ActiveUserService;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 인증 사용자와 Run을 확인하고 사건 범위의 분석 자료를 조회합니다. */
@Service
@RequiredArgsConstructor
public class CaseAnalysisSourceService {
  private static final int MAX_ITEMS = 100;
  private static final int MAX_TEXT_LENGTH = 12_000;
  private final ActiveUserService users;
  private final CaseDao cases;
  private final OrchestratorRunDao runs;
  private final GmailMessageDao messages;
  private final CaseEvidenceDao evidences;
  private final CaseInteractionDao interactions;
  private final CaseStatusHistoryDao histories;

  @Transactional(readOnly = true)
  public CaseAnalysisSource load(String loginId, CaseAnalysisRequest request) {
    var refundCase = requireCase(loginId, request);
    long caseId = refundCase.getId();
    var limitations = new ArrayList<String>();
    var emails = loadMessages(caseId, limitations);
    var evidenceSources = loadEvidences(caseId, refundCase.getUserId(), limitations);
    var answerSources = loadAnswers(caseId, limitations);
    var requirement = interactions.findLatestRequirement(caseId, "requirement:");
    if (requirement == null) {
      requirement = histories.findRegistrationPrompt(caseId);
    }
    var caseContext =
        new CaseContext(
            caseId,
            refundCase.getCasesStatus(),
            refundCase.getCaseType(),
            refundCase.getMerchantName(),
            refundCase.getPurchaseSite(),
            refundCase.getOrderNumber(),
            refundCase.getPurchaseDate(),
            refundCase.getPaymentAmount() == null
                ? null
                : refundCase.getPaymentAmount().longValueExact(),
            limitText(requirement, limitations),
            List.of(),
            evidenceSources.stream().map(EvidenceSource::getEvidenceId).toList(),
            emails.stream().map(item -> item.getMessageId()).toList());
    return new CaseAnalysisSource(
        caseContext,
        emails,
        evidenceSources,
        answerSources,
        limitations.stream().distinct().toList());
  }

  private Case requireCase(String loginId, CaseAnalysisRequest request) {
    if (request == null || request.getExecutionContext() == null) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
    var execution = request.getExecutionContext();
    if (execution.getRunId() == null
        || execution.getRunId() <= 0
        || execution.getCaseId() == null
        || execution.getCaseId() <= 0
        || execution.getStepId() == null
        || execution.getStepId().isBlank()
        || (request.getCaseContext() != null
            && !Objects.equals(request.getCaseContext().getCaseId(), execution.getCaseId()))) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
    long userId = users.requireActiveUserId(loginId);
    var run = runs.findOwnedById(execution.getRunId(), loginId);
    if (run == null || !Objects.equals(run.getCaseId(), execution.getCaseId())) {
      throw new BusinessException(ErrorCode.FORBIDDEN);
    }
    var refundCase = cases.findByIdAndUserId(execution.getCaseId(), userId);
    if (refundCase == null) {
      throw new BusinessException(ErrorCode.CASE_NOT_FOUND);
    }
    return refundCase;
  }

  private List<CaseEmailMessageResult> loadMessages(long caseId, List<String> limitations) {
    var emails = messages.findPageByCaseId(caseId, 0, MAX_ITEMS + 1);
    if (emails.size() > MAX_ITEMS) {
      limitations.add("이메일은 최근 100개만 조회했습니다. 이전 메일의 내용은 확인하지 못했습니다.");
    }
    emails = emails.stream().limit(MAX_ITEMS).toList();
    for (var email : emails) {
      email.setBody(limitText(email.getBody(), limitations));
    }
    return emails;
  }

  private List<EvidenceSource> loadEvidences(long caseId, long userId, List<String> limitations) {
    var evidenceRows = evidences.findByCaseIdAndUserId(caseId, userId);
    if (evidenceRows.size() > MAX_ITEMS) {
      limitations.add("증빙 설명은 최근 100개만 포함했습니다.");
    }
    var evidenceSources =
        evidenceRows.stream()
            .limit(MAX_ITEMS)
            .map(
                item ->
                    new EvidenceSource(
                        item.getId(),
                        item.getEvidenceType(),
                        limitText(item.getDescription(), limitations),
                        item.getCaseEvidencesAnalysisStatus()))
            .toList();
    if (!evidenceSources.isEmpty()) {
      limitations.add("증빙은 저장된 설명과 분석 상태만 조회했습니다. 파일 원문은 분석하지 않았습니다.");
    }
    return evidenceSources;
  }

  private List<AnswerSource> loadAnswers(long caseId, List<String> limitations) {
    var answers = interactions.findAnsweredByCaseId(caseId, MAX_ITEMS + 1);
    if (answers.size() > MAX_ITEMS) {
      limitations.add("사용자 답변은 최근 100개만 포함했습니다.");
    }
    var answerSources =
        answers.stream()
            .limit(MAX_ITEMS)
            .map(
                item ->
                    new AnswerSource(
                        item.getId(),
                        limitText(item.getPrompt(), limitations),
                        limitText(item.getResponse(), limitations)))
            .toList();
    return answerSources;
  }

  private String limitText(String text, List<String> limitations) {
    if (text == null || text.length() <= MAX_TEXT_LENGTH) {
      return text;
    }
    limitations.add("긴 자료는 앞 12000자만 포함했습니다. 생략된 부분은 확인하지 못했습니다.");
    return text.substring(0, MAX_TEXT_LENGTH);
  }
}
