package com.teamrefund.gre.service.cases;

import com.teamrefund.gre.dao.cases.CaseDao;
import com.teamrefund.gre.dao.cases.CaseEvidenceDao;
import com.teamrefund.gre.dao.cases.CaseInteractionDao;
import com.teamrefund.gre.dao.cases.CaseStatusHistoryDao;
import com.teamrefund.gre.dto.query.cases.CaseInteractionPageResult;
import com.teamrefund.gre.dto.request.cases.CaseInteractionAnswerRequest;
import com.teamrefund.gre.entity.cases.Case;
import com.teamrefund.gre.entity.orchestrator.OrchestratorRun;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.exception.ErrorCode;
import com.teamrefund.gre.service.auth.ActiveUserService;
import com.teamrefund.gre.service.orchestrator.run.OrchestratorRunService;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import tools.jackson.databind.json.JsonMapper;

@Service
@RequiredArgsConstructor
public class CaseInteractionService {
  private final ActiveUserService users;
  private final CaseDao cases;
  private final CaseInteractionDao interactions;
  private final CaseEvidenceDao evidences;
  private final CaseStatusHistoryDao histories;
  private final OrchestratorRunService runs;
  private final JsonMapper json;

  @Transactional(readOnly = true)
  public CaseInteractionPageResult list(
      String loginId, long caseId, String status, int page, int size) {
    if (page < 0
        || size < 1
        || size > 100
        || (status != null && !Set.of("PENDING", "ANSWERED", "CANCELLED").contains(status))) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
    requireCase(loginId, caseId, false);
    return new CaseInteractionPageResult(
        interactions.findPage(caseId, status, size, (long) page * size),
        interactions.count(caseId, status));
  }

  @Transactional
  public OrchestratorRun answer(
      String loginId, long caseId, long interactionId, CaseInteractionAnswerRequest request) {
    var refundCase = requireCase(loginId, caseId, true);
    var interaction = interactions.findById(caseId, interactionId);
    if (interaction == null) {
      throw new BusinessException(ErrorCode.CASE_INTERACTION_NOT_FOUND);
    }
    var response = request.getResponse();
    if (response.isNull() || response.toString().length() > 20000) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
    var ids =
        request.getEvidenceIds() == null
            ? List.<Long>of()
            : request.getEvidenceIds().stream().distinct().sorted().toList();
    var evidenceNames = new ArrayList<String>();
    for (long evidenceId : ids) {
      var evidence = evidences.findByCaseIdAndEvidenceId(caseId, evidenceId);
      // 답변에 연결하는 증빙은 해당 사건의 사진 이미지여야 합니다.
      if (evidence == null
          || evidence.getContentType() == null
          || !evidence.getContentType().startsWith("image/")) {
        throw new BusinessException(ErrorCode.INVALID_REQUEST);
      }
      evidenceNames.add(
          StringUtils.hasText(evidence.getFilename())
              ? evidence.getFilename().replaceAll("\\R+", " ").strip()
              : "사진 " + evidenceId);
    }
    String key = "interaction:" + interactionId;
    var existing = runs.findByTrigger(caseId, "USER_INFO_UPDATED", key);
    if (existing != null) {
      var previous =
          interaction.getResponse() == null ? null : json.readTree(interaction.getResponse());
      if (!"ANSWERED".equals(interaction.getCaseInteractionsStatus())
          || previous == null
          || !response.equals(previous.path("response"))
          || !json.valueToTree(ids).equals(previous.path("evidenceIds"))) {
        throw new BusinessException(ErrorCode.CASE_REQUIREMENT_CONFLICT);
      }
      return existing;
    }
    if (!"PENDING".equals(interaction.getCaseInteractionsStatus())
        || Set.of("CLOSED", "RESOLVED").contains(refundCase.getCasesStatus())) {
      throw new BusinessException(ErrorCode.CASE_REQUIREMENT_CONFLICT);
    }
    if (Set.of("TEXT", "FILE_UPLOAD").contains(interaction.getInteractionType())
        && (!response.isString() || (response.asString().isBlank() && ids.isEmpty()))) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
    var answerText = response.isString() ? response.asString().strip() : response.toString();
    if ("SELECT".equals(interaction.getInteractionType())) {
      var options =
          interaction.getOptions() == null ? null : json.readTree(interaction.getOptions());
      boolean matches = false;
      if (options != null && options.isArray()) {
        for (var option : options) {
          var value = option.isObject() ? option.path("value") : option;
          if (value.equals(response)) {
            matches = true;
            var label = option.path("label");
            if (label.isString() && StringUtils.hasText(label.asString())) {
              answerText = label.asString().strip();
            }
            break;
          }
        }
      }
      if (!matches) {
        throw new BusinessException(ErrorCode.INVALID_REQUEST);
      }
    }
    var requirement =
        interactions.findLatestRequirement(caseId, CaseRequirementService.TRIGGER_KEY_PREFIX);
    if (requirement == null) {
      requirement = histories.findRegistrationPrompt(caseId);
    }
    var addition = new StringBuilder("추가 확인 내용");
    if (interaction.getPrompt() != null && !interaction.getPrompt().isBlank()) {
      addition.append("\n확인 항목: ").append(interaction.getPrompt().strip());
    }
    if (!answerText.isBlank()
        && (!"FILE_UPLOAD".equals(interaction.getInteractionType()) || response.isString())) {
      addition.append("\n사용자 답변: ").append(answerText);
    }
    if (!evidenceNames.isEmpty()) {
      addition.append("\n제출한 증빙: ").append(String.join(", ", evidenceNames));
    }
    var updatedRequirement =
        requirement == null || requirement.isBlank()
            ? addition.toString()
            : requirement.strip() + "\n\n" + addition;
    var stored =
        json.valueToTree(
            Map.of("response", response, "evidenceIds", ids, "requirement", updatedRequirement));
    if (interactions.answerInteraction(
            caseId, interactionId, refundCase.getUserId(), stored.toString())
        != 1) {
      throw new BusinessException(ErrorCode.CASE_REQUIREMENT_CONFLICT);
    }
    var run = runs.enqueue(caseId, "USER_INFO_UPDATED", key);
    if (run == null) {
      throw new BusinessException(ErrorCode.CASE_REQUIREMENT_CONFLICT);
    }
    if (!"ANALYZING".equals(refundCase.getCasesStatus())) {
      if (cases.updateStatus(caseId, refundCase.getUserId(), "ANALYZING") != 1) {
        throw new BusinessException(ErrorCode.CASE_REQUIREMENT_CONFLICT);
      }
      histories.insertHistory(caseId, "ANALYZING", "추가 정보와 증빙이 제출되어 분석을 요청했습니다.");
    }
    return run;
  }

  private Case requireCase(String loginId, long caseId, boolean lock) {
    if (caseId <= 0) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
    long userId = users.requireActiveUserId(loginId);
    var refundCase =
        lock ? cases.lockByIdAndUserId(caseId, userId) : cases.findByIdAndUserId(caseId, userId);
    if (refundCase == null) {
      throw new BusinessException(ErrorCode.CASE_NOT_FOUND);
    }
    return refundCase;
  }
}
