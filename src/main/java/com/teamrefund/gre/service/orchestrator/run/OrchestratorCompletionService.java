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
import com.teamrefund.gre.exception.AiResponseException;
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
    var requiredInformation =
        result.getRequiredInformation() == null
            ? List.<RequiredInformation>of()
            : result.getRequiredInformation();
    if (REQUEST_USER_INFO.equals(result.getNextAction())) {
      validateQuestions(requiredInformation);
      saveQuestions(run.getCaseId(), runId, requiredInformation);
      requestUserInformation(refundCase);
    } else if (!requiredInformation.isEmpty()) {
      throw new AiResponseException("Questions require REQUEST_USER_INFO");
    }

    if (NextAction.DRAFT_EMAIL.name().equals(result.getNextAction())) {
      var draft = result.getEmailDraft();
      if (draft == null
          || !Objects.equals(draft.getCaseId(), refundCase.getId())
          || !Objects.equals(draft.getRecipientEmail(), refundCase.getMerchantEmail())) {
        throw new AiResponseException("Email draft does not match the active case");
      }
      var draftId = emailDrafts.saveGeneratedDraft(draft);
      parsedResult.put("emailDraftId", draftId);
      if (!"WAITING_APPROVAL".equals(refundCase.getCasesStatus())) {
        if (cases.updateStatus(run.getCaseId(), refundCase.getUserId(), "WAITING_APPROVAL") != 1
            || histories.insertHistory(
                    run.getCaseId(), "WAITING_APPROVAL", "이메일 초안이 작성되어 승인을 기다리고 있습니다.")
                != 1) {
          throw new IllegalStateException("Email draft case state was not saved");
        }
      }
    }
    if ("ANALYZING".equals(refundCase.getCasesStatus())
        && NextAction.REQUEST_REFUND_CONFIRMATION.name().equals(result.getNextAction())) {
      if (cases.updateStatus(run.getCaseId(), refundCase.getUserId(), "WAITING_REFUND") != 1
          || histories.insertHistory(
                  run.getCaseId(), "WAITING_REFUND", "판매자의 환불 처리 안내를 확인해 실제 환불 여부를 기다립니다.")
              != 1) {
        throw new IllegalStateException("Refund confirmation status was not saved");
      }
    } else if ("ANALYZING".equals(refundCase.getCasesStatus())
        && Set.of("FINISH_RUN", "WAIT_FOR_SELLER_REPLY").contains(result.getNextAction())) {
      if (cases.updateStatus(run.getCaseId(), refundCase.getUserId(), "IN_PROGRESS") != 1
          || histories.insertHistory(run.getCaseId(), "IN_PROGRESS", "사건 검토를 마치고 후속 조치를 기다립니다.")
              != 1) {
        throw new IllegalStateException("Reviewed case status was not saved");
      }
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

  private void requestUserInformation(Case refundCase) {
    if (NEED_USER_INFO.equals(refundCase.getCasesStatus())) {
      return;
    }
    if (cases.updateStatus(refundCase.getId(), refundCase.getUserId(), NEED_USER_INFO) != 1) {
      throw new IllegalStateException("Case state was not updated");
    }
    histories.insertHistory(refundCase.getId(), NEED_USER_INFO, "추가 정보와 증빙 제출을 요청했습니다.");
  }

  private void validateQuestions(List<RequiredInformation> questions) {
    if (questions.size() != 1) {
      throw new AiResponseException("Expected exactly one question");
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
        throw new AiResponseException("Invalid question");
      }
      if ("SELECT".equals(question.getInputType())) {
        if (question.getOptions() == null
            || question.getOptions().isEmpty()
            || question.getOptions().size() > 100) {
          throw new AiResponseException("Expected selection options");
        }
        var values = new HashSet<String>();
        for (var option : question.getOptions()) {
          if (option == null
              || option.getValue() == null
              || option.getValue().isBlank()
              || !values.add(option.getValue())
              || option.getLabel() == null
              || option.getLabel().isBlank()) {
            throw new AiResponseException("Invalid selection option");
          }
        }
      }
    }
  }
}
