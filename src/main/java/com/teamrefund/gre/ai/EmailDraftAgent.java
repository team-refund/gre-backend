package com.teamrefund.gre.ai;

import com.teamrefund.gre.ai.analysis.CaseAnalysisResult;
import com.teamrefund.gre.ai.email.EmailDraftRequest;
import com.teamrefund.gre.ai.email.EmailDraftResult;
import com.teamrefund.gre.ai.orchestrator.AgentExecutionContext;
import com.teamrefund.gre.ai.orchestrator.AgentResultStatus;
import com.teamrefund.gre.ai.orchestrator.OrchestratorState;
import com.teamrefund.gre.ai.policy.PolicyApplicability;
import com.teamrefund.gre.ai.policy.PolicyReviewResult;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.exception.ErrorCode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** 사건 정보를 바탕으로 이메일 초안을 작성하고 호출자에게 반환합니다. */
@Component
public class EmailDraftAgent {
  private final ChatClient chatClient;
  private final String draftPrompt;
  private final JsonMapper jsonMapper;
  private final BeanOutputConverter<DraftContent> responseConverter =
      new BeanOutputConverter<>(DraftContent.class);

  public EmailDraftAgent(ChatClient.Builder chatClientBuilder, JsonMapper jsonMapper)
      throws IOException {
    this.draftPrompt =
        new ClassPathResource("prompts/email-draft.txt").getContentAsString(StandardCharsets.UTF_8);
    this.chatClient = chatClientBuilder.build();
    this.jsonMapper = jsonMapper;
  }

  /** 사건 분석과 정책 검토 결과를 바탕으로 최초 이메일 초안을 생성합니다. */
  public EmailDraftResult generate(EmailDraftRequest request) {
    var draft = writeDraft(request, null);
    validateDraftContent(draft);
    return toResult(request, draft, false);
  }

  /** 사건 맥락을 참고해 편집 중인 초안에 사용자의 수정 지시를 반영합니다. */
  public EmailDraftResult revise(
      EmailDraftRequest draftContext,
      String currentSubject,
      String currentBody,
      String instructions) {
    if (isBlank(instructions)) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
    var revision = new RevisionInput(currentSubject, currentBody, instructions);
    var draft = writeDraft(draftContext, revision);
    if (draft.clarificationRequired()) {
      // 수정할 내용을 특정할 수 없으면 편집 중인 제목과 본문을 그대로 돌려줍니다.
      var unchangedDraft =
          new DraftContent(
              currentSubject, currentBody, "어떤 부분을 어떻게 수정할지 다시 알려 주세요.", List.of(), true);
      return toResult(draftContext, unchangedDraft, true);
    }

    validateDraftContent(draft);
    return toResult(draftContext, draft, false);
  }

  /** 현재 Run의 사건과 분석 결과로 최초 이메일 초안 요청을 조립합니다. */
  public EmailDraftRequest createEmailDraftRequest(
      OrchestratorState state,
      String stepId,
      String parentStepId,
      String purpose,
      String recipientEmail,
      String language,
      List<Long> attachmentEvidenceIds) {
    if (state == null || state.getCaseContext() == null) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
    var caseContext = state.getCaseContext();
    return new EmailDraftRequest(
        new AgentExecutionContext(state.getRunId(), caseContext.getCaseId(), stepId, parentStepId),
        caseContext,
        state.getCaseAnalysisResult(),
        state.getPolicyReviewResult(),
        purpose,
        recipientEmail,
        language,
        attachmentEvidenceIds);
  }

  // 최초 생성과 수정이 공유하는 모델 호출

  private DraftContent writeDraft(EmailDraftRequest request, RevisionInput revision) {
    validateRequest(request);
    var promptInput = PromptInput.from(request, revision);
    return callModel(promptInput);
  }

  private static void validateRequest(EmailDraftRequest request) {
    if (request == null
        || request.getCaseContext() == null
        || request.getExecutionContext() == null
        || request.getExecutionContext().getCaseId() == null) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
  }

  private DraftContent callModel(Map<String, Object> promptInput) {
    DraftContent draft;
    try {
      String response =
          chatClient
              .prompt()
              .system(draftPrompt)
              .user(
                  jsonMapper.writeValueAsString(promptInput)
                      + "\n\n"
                      + responseConverter.getFormat())
              .call()
              .content();
      draft = isBlank(response) ? null : responseConverter.convert(response);
    } catch (RuntimeException cause) {
      var failure = new BusinessException(ErrorCode.EMAIL_DRAFT_GENERATION_FAILED);
      failure.initCause(cause);
      throw failure;
    }
    if (draft == null) {
      throw new BusinessException(ErrorCode.EMAIL_DRAFT_GENERATION_FAILED);
    }
    return draft;
  }

  // 모델 응답 검증과 호출자용 결과 변환

  private static void validateDraftContent(DraftContent draft) {
    if (isBlank(draft.subject()) || isBlank(draft.body())) {
      throw new BusinessException(ErrorCode.EMAIL_DRAFT_GENERATION_FAILED);
    }
  }

  private static EmailDraftResult toResult(
      EmailDraftRequest request, DraftContent draft, boolean clarificationRequired) {
    var result =
        new EmailDraftResult(
            request.getExecutionContext().getCaseId(),
            AgentResultStatus.COMPLETED,
            request.getPurpose(),
            request.getRecipientEmail(),
            draft.subject(),
            draft.body(),
            request.getAttachmentEvidenceIds(),
            draft.summary(),
            emptyIfNull(draft.missingInformation()),
            null);
    result.setClarificationRequired(clarificationRequired);
    return result;
  }

  private record DraftContent(
      String subject,
      String body,
      String summary,
      List<String> missingInformation,
      boolean clarificationRequired) {}

  private static boolean isBlank(String value) {
    return value == null || value.isBlank();
  }

  private static <T> List<T> emptyIfNull(List<T> items) {
    return items == null ? List.of() : items;
  }

  private record RevisionInput(String currentSubject, String currentBody, String instructions) {}

  /** 모델에 전달할 필드와 검증된 근거만 선별해 프롬프트 입력을 구성합니다. */
  private static final class PromptInput {
    static Map<String, Object> from(EmailDraftRequest request, RevisionInput revision) {
      var caseContext = request.getCaseContext();
      Map<String, Object> context = new LinkedHashMap<>();
      context.put(
          "caseContext",
          new CaseInput(
              caseContext.getMerchantName(),
              caseContext.getOrderNumber(),
              caseContext.getPurchasedAt(),
              caseContext.getPaymentAmountKrw(),
              caseContext.getRequestedResolution()));
      var analysis = request.getCaseAnalysisResult();
      if (analysis != null && analysis.getStatus() == AgentResultStatus.COMPLETED) {
        context.put("caseAnalysisResult", selectCaseAnalysis(analysis));
      }
      var policy = request.getPolicyReviewResult();
      if (policy != null) {
        context.put("policyClauses", selectApplicableClauses(policy));
      }
      context.put("purpose", request.getPurpose());
      context.put("language", request.getLanguage());
      if (revision != null) {
        context.put("revision", revision);
      }
      return context;
    }

    // 검증된 사실과 적용 가능한 조항은 입력에서 나타난 순서대로 중복을 제거합니다.
    private static AnalysisInput selectCaseAnalysis(CaseAnalysisResult analysis) {
      Set<FactInput> facts = new LinkedHashSet<>();
      for (var fact : emptyIfNull(analysis.getVerifiedFacts())) {
        if (fact.isVerified()) {
          facts.add(new FactInput(fact.getField(), fact.getValue()));
        }
      }
      return new AnalysisInput(List.copyOf(facts));
    }

    private static List<PolicyInput> selectApplicableClauses(PolicyReviewResult policy) {
      Set<String> applicableChunkIds = new HashSet<>();
      for (var review : emptyIfNull(policy.getReviews())) {
        if (review.getApplicability() == PolicyApplicability.APPLICABLE
            && review.getChunkId() != null) {
          applicableChunkIds.add(review.getChunkId());
        }
      }
      Set<PolicyInput> clauses = new LinkedHashSet<>();
      for (var clause : emptyIfNull(policy.getClauses())) {
        if (applicableChunkIds.contains(clause.getChunkId())) {
          clauses.add(new PolicyInput(clause.getPolicyName(), clause.getOriginalTextEn()));
        }
      }
      return List.copyOf(clauses);
    }

    private record CaseInput(
        String merchantName,
        String orderNumber,
        LocalDate purchasedAt,
        Long paymentAmountKrw,
        String requestedResolution) {}

    private record AnalysisInput(List<FactInput> verifiedFacts) {}

    private record FactInput(String field, String value) {}

    private record PolicyInput(String policyName, String originalTextEn) {}
  }
}
