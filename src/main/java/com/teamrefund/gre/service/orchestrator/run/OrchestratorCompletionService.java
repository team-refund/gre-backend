package com.teamrefund.gre.service.orchestrator.run;

import com.teamrefund.gre.ai.orchestrator.AgentStepResult;
import com.teamrefund.gre.ai.orchestrator.NextAction;
import com.teamrefund.gre.ai.orchestrator.OrchestratorEngine;
import com.teamrefund.gre.ai.orchestrator.RequiredInformation;
import com.teamrefund.gre.dao.cases.CaseDao;
import com.teamrefund.gre.dao.cases.CaseInteractionDao;
import com.teamrefund.gre.dao.cases.CaseStatusHistoryDao;
import com.teamrefund.gre.dao.orchestrator.OrchestratorRunDao;
import com.teamrefund.gre.entity.cases.Case;
import com.teamrefund.gre.entity.cases.CaseInteraction;
import com.teamrefund.gre.exception.AgentException;
import com.teamrefund.gre.service.email.EmailDraftTransactionService;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** 지휘자의 최종 판단을 검증하고 질문·사건 상태·Run 완료를 하나의 트랜잭션으로 저장합니다. */
@Service
@RequiredArgsConstructor
@Slf4j
public class OrchestratorCompletionService {
  private static final String REQUEST_USER_INFO = "REQUEST_USER_INFO";
  private static final String NEED_USER_INFO = "NEED_USER_INFO";

  private final CaseDao cases;
  private final CaseInteractionDao interactions;
  private final CaseStatusHistoryDao histories;
  private final OrchestratorRunDao runs;
  private final JsonMapper json;
  private final EmailDraftTransactionService emailDrafts;

  @Transactional
  public void complete(long runId, OrchestratorEngine.Result result, List<AgentStepResult> steps) {
    // 답변 제출과 잠금 순서를 맞추기 위해 사건을 먼저 잠그고 Run을 잠급니다.
    if (result == null || result.getResultData() == null) {
      throw new IllegalArgumentException("Missing orchestrator result");
    }

    // 판단 결과를 JSON 객체로 읽어 완료 스냅샷의 result에 넣습니다.
    var parsedResult =
        json.readValue(result.getResultData(), new TypeReference<Map<String, Object>>() {});
    if (parsedResult == null) {
      throw new IllegalArgumentException("Missing result data");
    }
    var run = runs.findById(runId);
    if (run == null) {
      throw new IllegalStateException("Run does not exist");
    }
    var refundCase = cases.findById(run.getCaseId());
    if (refundCase == null) {
      throw new IllegalStateException("Run case does not exist");
    }
    refundCase = cases.lockByIdAndUserId(refundCase.getId(), refundCase.getUserId());
    run = runs.lockById(runId);
    if (refundCase == null || run == null) {
      throw new IllegalStateException("Run or case disappeared before completion");
    }
    if (!"PROCESSING".equals(run.getOrchestratorRunsStatus())) {
      return;
    }
    if (Set.of("CLOSED", "RESOLVED").contains(refundCase.getCasesStatus())) {
      throw new IllegalStateException("Case is no longer active");
    }
    boolean waitsForApproval = NextAction.WAIT_FOR_APPROVAL.name().equals(result.getNextAction());
    if (waitsForApproval && !emailDrafts.hasLatestDraftAwaitingApproval(refundCase.getId())) {
      throw AgentException.invalidResponse("Approval requires an email draft awaiting approval");
    }
    var decisionReason = getDecisionReason(parsedResult);
    var requiredInformation =
        result.getRequiredInformation() == null
            ? List.<RequiredInformation>of()
            : result.getRequiredInformation();
    boolean retry = run.getTriggerKey() != null && run.getTriggerKey().startsWith("retry:");
    if (retry) {
      interactions.cancelPendingByCaseId(run.getCaseId());
    }
    if (REQUEST_USER_INFO.equals(result.getNextAction())) {
      validateQuestions(requiredInformation);
      saveQuestions(run.getCaseId(), runId, requiredInformation);
      requestUserInformation(refundCase, decisionReason);
    } else if (!requiredInformation.isEmpty()) {
      throw AgentException.invalidResponse("Questions require REQUEST_USER_INFO");
    }

    if (NextAction.DRAFT_EMAIL.name().equals(result.getNextAction())) {
      var draft = result.getEmailDraft();
      if (draft == null
          || !Objects.equals(draft.getCaseId(), refundCase.getId())
          || !Objects.equals(draft.getRecipientEmail(), refundCase.getMerchantEmail())) {
        throw AgentException.invalidResponse("Email draft does not match the active case");
      }
      var draftId = emailDrafts.saveGeneratedDraft(draft);
      parsedResult.put("emailDraftId", draftId);
      if (!"WAITING_APPROVAL".equals(refundCase.getCasesStatus())) {
        updateCaseStatus(
            refundCase, "WAITING_APPROVAL", decisionReason, "??? ??? ???? ??? ???? ????.");
      }
    }
    if (waitsForApproval || retry || "ANALYZING".equals(refundCase.getCasesStatus())) {
      updateStatusForDecision(refundCase, result.getNextAction(), decisionReason);
    }
    var snapshot =
        Map.of(
            "steps", steps,
            "result", parsedResult,
            "requiredInformation", requiredInformation);
    if (runs.markCompleted(runId, result.getNextAction(), json.writeValueAsString(snapshot)) != 1) {
      throw new IllegalStateException("Run was not completed");
    }
    if (parsedResult.get("emailDraftId") instanceof Long draftId) {
      log.info("Run 이메일 초안 저장. runId={}, caseId={}, draftId={}", runId, run.getCaseId(), draftId);
    }
  }

  private void updateStatusForDecision(Case refundCase, String action, String reason) {
    var status =
        switch (action) {
          case "WAIT_FOR_APPROVAL" -> "WAITING_APPROVAL";
          case "REQUEST_REFUND_CONFIRMATION" -> "WAITING_REFUND";
          case "FINISH_RUN", "WAIT_FOR_SELLER_REPLY", "PREPARE_RELIEF_DOCUMENTS" -> "IN_PROGRESS";
          default -> null;
        };
    if (status != null && !status.equals(refundCase.getCasesStatus())) {
      var description =
          switch (status) {
            case "WAITING_APPROVAL" -> "기존 이메일 초안의 승인을 기다립니다.";
            case "WAITING_REFUND" -> "환불이 실제로 반영됐는지 확인해 주세요.";
            default -> "검토 결과에 따라 사건을 계속 진행합니다.";
          };
      updateCaseStatus(refundCase, status, reason, description);
    }
  }

  private void saveQuestions(long caseId, long runId, List<RequiredInformation> questions) {
    // 질문은 생성한 Run과 연결합니다. 이후 사용자 답변은 별도의 Run을 생성합니다.
    for (var question : questions) {
      var interaction = new CaseInteraction();
      interaction.setCaseId(caseId);
      interaction.setRunId(runId);
      interaction.setInteractionType(question.getInputType());
      interaction.setPrompt(question.getQuestion());
      interaction.setOptions(json.writeValueAsString(question.getOptions()));
      if (interactions.insertInteraction(interaction) != 1) {
        throw new IllegalStateException("Question was not saved");
      }
    }
  }

  private String getDecisionReason(Map<String, Object> result) {
    if (result.get("decision") instanceof Map<?, ?> decision
        && decision.get("reason") instanceof String reason
        && !reason.isBlank()) {
      return reason.strip();
    }
    return null;
  }

  private void requestUserInformation(Case refundCase, String decisionReason) {
    if (!NEED_USER_INFO.equals(refundCase.getCasesStatus())) {
      updateCaseStatus(refundCase, NEED_USER_INFO, decisionReason, "?? ??? ?? ??? ??????.");
    }
  }

  private void updateCaseStatus(
      Case refundCase, String status, String decisionReason, String fallbackDescription) {
    var description = decisionReason == null ? fallbackDescription : decisionReason;
    if (cases.updateStatus(refundCase.getId(), refundCase.getUserId(), status) != 1
        || histories.insertHistory(refundCase.getId(), status, description) != 1) {
      throw new IllegalStateException("Case status or history was not saved");
    }
  }

  private void validateQuestions(List<RequiredInformation> questions) {
    if (questions.size() != 1) {
      throw AgentException.invalidResponse("Expected exactly one question");
    }
    var keys = new HashSet<String>();
    for (var question : questions) {
      if (question == null
          || question.getKey() == null
          || question.getKey().isBlank()
          || !keys.add(question.getKey())
          || question.getQuestion() == null
          || question.getQuestion().isBlank()
          || question.getQuestion().length() > 10000
          || question.getInputType() == null
          || !Set.of("TEXT", "SELECT", "FILE_UPLOAD").contains(question.getInputType())) {
        throw AgentException.invalidResponse("Invalid question");
      }
      if ("SELECT".equals(question.getInputType())) {
        if (question.getOptions() == null
            || question.getOptions().isEmpty()
            || question.getOptions().size() > 100) {
          throw AgentException.invalidResponse("Expected selection options");
        }
        var values = new HashSet<String>();
        for (var option : question.getOptions()) {
          if (option == null
              || option.getValue() == null
              || option.getValue().isBlank()
              || !values.add(option.getValue())
              || option.getLabel() == null
              || option.getLabel().isBlank()) {
            throw AgentException.invalidResponse("Invalid selection option");
          }
        }
      }
    }
  }
}
