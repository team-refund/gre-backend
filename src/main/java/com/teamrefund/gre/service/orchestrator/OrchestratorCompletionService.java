package com.teamrefund.gre.service.orchestrator;

import com.teamrefund.gre.ai.orchestrator.AgentStepResult;
import com.teamrefund.gre.ai.orchestrator.OrchestratorEngine;
import com.teamrefund.gre.ai.orchestrator.RequiredInformation;
import com.teamrefund.gre.dao.cases.CaseDao;
import com.teamrefund.gre.dao.cases.CaseInteractionDao;
import com.teamrefund.gre.dao.cases.CaseStatusHistoryDao;
import com.teamrefund.gre.dao.orchestrator.OrchestratorRunDao;
import com.teamrefund.gre.entity.cases.Case;
import com.teamrefund.gre.entity.cases.CaseInteraction;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@Service
@RequiredArgsConstructor
public class OrchestratorCompletionService {
  private static final String REQUEST_USER_INFO = "REQUEST_USER_INFO";
  private static final String NEED_USER_INFO = "NEED_USER_INFO";

  private final CaseDao cases;
  private final CaseInteractionDao interactions;
  private final CaseStatusHistoryDao histories;
  private final OrchestratorRunDao runs;
  private final JsonMapper json;

  @Transactional
  public void complete(long runId, OrchestratorEngine.Result result, List<AgentStepResult> steps) {
    if (result == null || result.getResultData() == null) {
      throw new IllegalArgumentException("Missing orchestrator result");
    }
    var parsedResult = json.readTree(result.getResultData());
    if (parsedResult == null || parsedResult.isNull()) {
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
      throw new IllegalArgumentException("Questions require REQUEST_USER_INFO");
    }
    var snapshot =
        Map.of(
            "steps", steps,
            "result", parsedResult,
            "requiredInformation", requiredInformation);
    if (runs.markCompleted(runId, result.getNextAction(), json.writeValueAsString(snapshot)) != 1) {
      throw new IllegalStateException("Run was not completed");
    }
  }

  private void saveQuestions(long caseId, long runId, List<RequiredInformation> questions) {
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
    if (questions.isEmpty() || questions.size() > 20) {
      throw new IllegalArgumentException("Expected 1 to 20 questions");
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
        throw new IllegalArgumentException("Invalid question");
      }
      if ("SELECT".equals(question.getInputType())) {
        if (question.getOptions() == null
            || question.getOptions().isEmpty()
            || question.getOptions().size() > 100) {
          throw new IllegalArgumentException("Expected selection options");
        }
        var values = new HashSet<String>();
        for (var option : question.getOptions()) {
          if (option == null
              || option.getValue() == null
              || option.getValue().isBlank()
              || !values.add(option.getValue())
              || option.getLabel() == null
              || option.getLabel().isBlank()) {
            throw new IllegalArgumentException("Invalid selection option");
          }
        }
      }
    }
  }
}
