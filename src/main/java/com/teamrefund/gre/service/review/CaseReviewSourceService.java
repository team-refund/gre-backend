package com.teamrefund.gre.service.review;

import com.teamrefund.gre.ai.analysis.EvidenceAnalysisResult;
import com.teamrefund.gre.ai.orchestrator.AgentResultStatus;
import com.teamrefund.gre.ai.orchestrator.CaseContext;
import com.teamrefund.gre.ai.review.CaseReviewRequest;
import com.teamrefund.gre.ai.review.CaseReviewSource;
import com.teamrefund.gre.ai.review.CaseReviewSource.AnswerSource;
import com.teamrefund.gre.ai.review.CaseReviewSource.EvidenceSource;
import com.teamrefund.gre.dao.cases.CaseDao;
import com.teamrefund.gre.dao.cases.CaseEvidenceDao;
import com.teamrefund.gre.dao.cases.CaseInteractionDao;
import com.teamrefund.gre.dao.cases.CaseStatusHistoryDao;
import com.teamrefund.gre.dao.gmail.GmailMessageDao;
import com.teamrefund.gre.dao.orchestrator.OrchestratorRunDao;
import com.teamrefund.gre.dto.query.gmail.CaseEmailMessageResult;
import com.teamrefund.gre.entity.cases.Case;
import com.teamrefund.gre.entity.orchestrator.OrchestratorRun;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.exception.ErrorCode;
import com.teamrefund.gre.service.auth.ActiveUserService;
import com.teamrefund.gre.service.cases.CaseLifecycleService;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 인증 사용자와 Run을 확인하고 사건 범위의 분석 자료를 조회합니다. */
@Service
@RequiredArgsConstructor
@Slf4j
public class CaseReviewSourceService {
  private static final int MAX_ITEMS = 100;
  private static final int MAX_TEXT_LENGTH = 12_000;
  private final ActiveUserService users;
  private final CaseDao cases;
  private final OrchestratorRunDao runs;
  private final GmailMessageDao messages;
  private final CaseEvidenceDao evidences;
  private final CaseInteractionDao interactions;
  private final CaseStatusHistoryDao histories;

  /** 요청의 자료를 신뢰하지 않고 DB에서 다시 조회합니다. 외부 모델 호출은 포함하지 않습니다. */
  @Transactional(readOnly = true)
  public CaseReviewSource load(String loginId, CaseReviewRequest request) {
    return load(loginId, request, List.of());
  }

  @Transactional(readOnly = true)
  public CaseReviewSource load(
      String loginId, CaseReviewRequest request, List<EvidenceAnalysisResult> analyses) {
    var run = runs.findOwnedById(request.getExecutionContext().getRunId(), loginId);
    var refundCase = requireCase(loginId, request, run);
    long caseId = refundCase.getId();
    var limitations = new ArrayList<String>();
    var emails = loadMessages(caseId, run, limitations);
    var runDescriptions = new HashMap<Long, String>();
    for (var analysis : analyses) {
      if (Objects.equals(analysis.getCaseId(), caseId)
          && analysis.getStatus() == AgentResultStatus.COMPLETED) {
        runDescriptions.put(analysis.getEvidenceId(), analysis.getSummary());
      }
    }
    var evidenceSources =
        loadEvidences(caseId, refundCase.getUserId(), limitations, runDescriptions);
    var answerSources = loadAnswers(caseId, limitations);
    // 사용자가 요구사항을 수정했다면 최신 입력을 우선하고, 없으면 최초 등록 내용을 사용합니다.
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
            refundCase.getPaymentAmount(),
            limitText(requirement, limitations),
            List.of(),
            evidenceSources.stream().map(EvidenceSource::getEvidenceId).toList(),
            emails.stream().map(item -> item.getMessageId()).toList());
    return new CaseReviewSource(
        caseContext,
        emails,
        evidenceSources,
        answerSources,
        limitations.stream().distinct().toList());
  }

  /** 활성 사용자, Run 소유권, 요청 사건과 Run의 연결을 확인합니다. */
  private Case requireCase(String loginId, CaseReviewRequest request, OrchestratorRun run) {
    var execution = request.getExecutionContext();
    long userId = users.requireActiveUserId(loginId);
    if (run == null) {
      var storedRun = runs.findById(execution.getRunId());
      log.warn(
          "사건 검토 권한 거절. runId={}, caseId={}, userId={}, reason={}",
          execution.getRunId(),
          execution.getCaseId(),
          userId,
          storedRun == null ? "RUN_NOT_FOUND" : "RUN_NOT_OWNED");
      throw new BusinessException(ErrorCode.FORBIDDEN);
    }
    if (!Objects.equals(run.getCaseId(), execution.getCaseId())) {
      log.warn(
          "사건 검토 권한 거절. runId={}, caseId={}, runCaseId={}, reason=RUN_CASE_MISMATCH",
          execution.getRunId(),
          execution.getCaseId(),
          run.getCaseId());
      throw new BusinessException(ErrorCode.FORBIDDEN);
    }
    var refundCase = cases.findByIdAndUserId(execution.getCaseId(), userId);
    if (refundCase == null) {
      throw new BusinessException(ErrorCode.CASE_NOT_FOUND);
    }
    return refundCase;
  }

  /** 저장된 메일을 최신순으로 조회합니다. 상한보다 한 건 더 읽어 생략 여부를 확인합니다. */
  private List<CaseEmailMessageResult> loadMessages(
      long caseId, OrchestratorRun run, List<String> limitations) {
    var recent = messages.findPageByCaseId(caseId, 0, MAX_ITEMS + 1);
    var emails = new ArrayList<CaseEmailMessageResult>();
    if (CaseLifecycleService.EMAIL_RECEIVED.equals(run.getTriggerType())) {
      var message = messages.findByCaseIdAndMessageId(caseId, replyMessageId(run));
      if (message == null || !"INBOUND".equals(message.getDirection())) {
        throw new BusinessException(ErrorCode.CASE_EMAIL_MESSAGE_NOT_FOUND);
      }
      emails.add(message);
      limitations.add("이번 검토는 선택한 수신 메일 ID " + message.getMessageId() + "의 후속 조치를 확인합니다.");
    }
    var selectedId = emails.isEmpty() ? null : emails.getFirst().getMessageId();
    var others =
        recent.stream().filter(email -> !Objects.equals(email.getMessageId(), selectedId)).toList();
    if (emails.size() + others.size() > MAX_ITEMS) {
      limitations.add("선택한 메일과 최근 이메일을 합해 최대 100개를 검토했습니다.");
    }
    emails.addAll(others.stream().limit(MAX_ITEMS - emails.size()).toList());
    for (var email : emails) {
      email.setBody(limitText(email.getBody(), limitations));
    }
    return emails;
  }

  private long replyMessageId(OrchestratorRun run) {
    while (run.getTriggerKey().startsWith("retry:")) {
      var previous =
          runs.findById(Long.parseLong(run.getTriggerKey().substring("retry:".length())));
      if (previous == null
          || previous.getId() >= run.getId()
          || !Objects.equals(previous.getCaseId(), run.getCaseId())
          || !CaseLifecycleService.EMAIL_RECEIVED.equals(previous.getTriggerType())) {
        throw new IllegalStateException("Reply run retry does not match its source");
      }
      run = previous;
    }
    return Long.parseLong(run.getTriggerKey().split(":", 2)[0]);
  }

  /** 증빙 설명과 기존 분석 상태만 사용하며 파일 경로·바이너리는 모델 입력에서 제외합니다. */
  private List<EvidenceSource> loadEvidences(
      long caseId, long userId, List<String> limitations, Map<Long, String> runDescriptions) {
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
                        limitText(
                            runDescriptions.getOrDefault(item.getId(), item.getDescription()),
                            limitations),
                        runDescriptions.containsKey(item.getId())
                            ? "COMPLETED"
                            : item.getCaseEvidencesAnalysisStatus()))
            .toList();
    if (!evidenceSources.isEmpty()) {
      limitations.add("증빙 설명은 AI 이미지 분석으로 작성되었으며, 해석에 오류나 누락이 있을 수 있습니다.");
    }
    return evidenceSources;
  }

  /** 답변 당시 질문과 사용자 응답을 함께 제공해 짧은 답변의 맥락을 유지합니다. */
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

  /** 긴 본문을 제한하고 생략 사실을 남겨 전체 자료를 검토한 것으로 오인하지 않게 합니다. */
  private String limitText(String text, List<String> limitations) {
    if (text == null || text.length() <= MAX_TEXT_LENGTH) {
      return text;
    }
    limitations.add("긴 자료는 앞 12000자만 포함했습니다. 생략된 부분은 확인하지 못했습니다.");
    return text.substring(0, MAX_TEXT_LENGTH);
  }
}
