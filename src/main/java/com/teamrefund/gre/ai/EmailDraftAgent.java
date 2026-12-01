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
import java.util.function.Consumer;
import java.util.stream.Collectors;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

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

  /** 사건 분석과 정책 검토 결과를 바탕으로 최초 이메일 초안을 생성합니다. */
  public EmailDraftResult generate(EmailDraftRequest request) {
    return generate(request, null);
  }

  /** 모델 출력 조각을 전달하고, 검증된 최초 초안을 반환합니다. */
  public EmailDraftResult generate(EmailDraftRequest request, Consumer<String> onChunk) {
    return writeDraft(request, null, onChunk);
  }

  /** 현재 초안에 사용자의 수정 지시를 반영합니다. */
  public EmailDraftResult revise(
      EmailDraftRequest request, String currentSubject, String currentBody, String instructions) {
    return revise(request, currentSubject, currentBody, instructions, null);
  }

  /** 모델의 JSON 출력 조각을 전달하고, 검증된 수정 결과를 반환합니다. */
  public EmailDraftResult revise(
      EmailDraftRequest request,
      String currentSubject,
      String currentBody,
      String instructions,
      Consumer<String> onChunk) {
    if (isBlank(instructions)) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
    return writeDraft(
        request, new RevisionInput(currentSubject, currentBody, instructions), onChunk);
  }

  private EmailDraftResult writeDraft(
      EmailDraftRequest request, RevisionInput revision, Consumer<String> onChunk) {
    if (request == null
        || request.getCaseContext() == null
        || request.getExecutionContext() == null
        || request.getExecutionContext().getCaseId() == null) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
    var context = buildContext(request, revision);
    DraftContent draft;
    try {
      String outputFormat = responseConverter.getFormat() + "\nJSON의 첫 번째 필드에 summary를 작성하세요.";
      String response =
          chatClient
              .prompt()
              .system(draftPrompt)
              .user(jsonMapper.writeValueAsString(context) + "\n\n" + outputFormat)
              .stream()
              .content()
              .doOnNext(
                  chunk -> {
                    if (onChunk != null) {
                      onChunk.accept(chunk);
                    }
                  })
              .collect(Collectors.joining())
              .block();
      draft = isBlank(response) ? null : responseConverter.convert(response);
    } catch (RuntimeException cause) {
      var failure = new BusinessException(ErrorCode.EMAIL_DRAFT_GENERATION_FAILED);
      failure.initCause(cause);
      throw failure;
    }
    boolean needsClarification = revision != null && draft != null && draft.clarificationRequired();
    if (draft == null
        || (!needsClarification && (isBlank(draft.subject()) || isBlank(draft.body())))) {
      throw new BusinessException(ErrorCode.EMAIL_DRAFT_GENERATION_FAILED);
    }

    var result =
        new EmailDraftResult(
            request.getExecutionContext().getCaseId(),
            AgentResultStatus.COMPLETED,
            request.getPurpose(),
            request.getRecipientEmail(),
            needsClarification ? revision.currentSubject() : draft.subject(),
            needsClarification ? revision.currentBody() : draft.body(),
            request.getAttachmentEvidenceIds(),
            needsClarification ? "어떤 부분을 어떻게 수정할지 다시 알려 주세요." : draft.summary(),
            needsClarification ? List.of() : emptyIfNull(draft.missingInformation()),
            null);
    result.setClarificationRequired(needsClarification);
    return result;
  }

  private Map<String, Object> buildContext(EmailDraftRequest request, RevisionInput revision) {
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

  private AnalysisInput selectCaseAnalysis(CaseAnalysisResult analysis) {
    Set<FactInput> facts = new LinkedHashSet<>();
    for (var fact : emptyIfNull(analysis.getVerifiedFacts())) {
      if (fact.isVerified()) {
        facts.add(new FactInput(fact.getField(), fact.getValue()));
      }
    }

    return new AnalysisInput(List.copyOf(facts));
  }

  private List<PolicyInput> selectApplicableClauses(PolicyReviewResult policy) {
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

  private static boolean isBlank(String value) {
    return value == null || value.isBlank();
  }

  private static <T> List<T> emptyIfNull(List<T> items) {
    return items == null ? List.of() : items;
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

  private record RevisionInput(String currentSubject, String currentBody, String instructions) {}

  private record DraftContent(
      String subject,
      String body,
      String summary,
      List<String> missingInformation,
      boolean clarificationRequired) {}
}
