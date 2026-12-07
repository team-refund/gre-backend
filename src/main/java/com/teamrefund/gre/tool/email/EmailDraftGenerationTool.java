package com.teamrefund.gre.tool.email;

import com.teamrefund.gre.ai.email.EmailDraftRequest;
import com.teamrefund.gre.ai.email.EmailDraftResult;
import com.teamrefund.gre.ai.orchestrator.AgentResultStatus;
import com.teamrefund.gre.ai.policy.ClauseReview;
import com.teamrefund.gre.ai.policy.PolicyApplicability;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.exception.ErrorCode;
import com.teamrefund.gre.tool.email.EmailDraftModels.AnalysisInput;
import com.teamrefund.gre.tool.email.EmailDraftModels.CaseInput;
import com.teamrefund.gre.tool.email.EmailDraftModels.DraftContent;
import com.teamrefund.gre.tool.email.EmailDraftModels.FactInput;
import com.teamrefund.gre.tool.email.EmailDraftModels.PolicyInput;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import tools.jackson.databind.json.JsonMapper;

/** 사건 정보를 바탕으로 최초 이메일 초안을 생성합니다. */
@Component
public class EmailDraftGenerationTool {
  private static final String DRAFT_GENERATION_CONTEXT_KEY = "draftGeneration";

  private final ChatClient chatClient;
  private final String draftPrompt;
  private final JsonMapper jsonMapper;
  private final BeanOutputConverter<DraftContent> responseConverter =
      new BeanOutputConverter<>(DraftContent.class);

  public EmailDraftGenerationTool(ChatClient.Builder chatClientBuilder, JsonMapper jsonMapper)
      throws IOException {
    this.draftPrompt =
        new ClassPathResource("prompts/email-draft-generate.md")
            .getContentAsString(StandardCharsets.UTF_8);
    this.chatClient = chatClientBuilder.build();
    this.jsonMapper = jsonMapper;
  }

  // ==================== 도구 진입점 · 최초 초안 생성 ====================

  public DraftGeneration prepareGeneration(EmailDraftRequest request) {
    validateRequest(request);
    return new DraftGeneration(request);
  }

  @Tool(description = "현재 사건의 분석과 정책 검토 결과로 최초 이메일 초안을 생성합니다.", returnDirect = true)
  public EmailDraftResult generate(ToolContext context) {
    var generation = (DraftGeneration) context.getContext().get(DRAFT_GENERATION_CONTEXT_KEY);
    // 같은 실행에서 도구가 다시 호출되면 이미 검증한 생성 결과를 반환한다.
    if (generation.result == null) {
      var request = generation.request;
      var draft = callModel(PromptInput.from(request));
      validateDraftContent(draft);
      generation.result = toResult(request, draft);
    }
    return generation.result;
  }

  // ==================== 모델 호출 · 응답 변환 ====================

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
      // 출력 형식에 맞춘 JSON을 읽은 뒤 제목과 본문의 필수 값은 별도로 검사한다.
      draft = StringUtils.hasText(response) ? responseConverter.convert(response) : null;
    } catch (RuntimeException cause) {
      var failure = new BusinessException(ErrorCode.EMAIL_DRAFT_GENERATION_FAILED);
      failure.initCause(cause);
      throw failure;
    }
    return draft;
  }

  private static EmailDraftResult toResult(EmailDraftRequest request, DraftContent draft) {
    return new EmailDraftResult(
        request.getExecutionContext().getCaseId(),
        AgentResultStatus.COMPLETED,
        request.getPurpose(),
        request.getRecipientEmail(),
        draft.subject(),
        draft.body(),
        request.getAttachmentEvidenceIds(),
        draft.summary(),
        Objects.requireNonNullElse(draft.missingInformation(), List.of()),
        null);
  }

  // ==================== 프롬프트 입력 · 사건 분석과 정책 근거 선별 ====================

  /** 모델에 전달할 필드와 검증된 근거만 선별해 프롬프트 입력을 구성합니다. */
  private static final class PromptInput {
    static Map<String, Object> from(EmailDraftRequest request) {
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
      var analysis = request.getCaseReviewResult();
      if (analysis != null && analysis.getStatus() == AgentResultStatus.COMPLETED) {
        // 출처와 검증 여부를 함께 전달하고 동일한 사실은 한 번만 포함합니다.
        Set<FactInput> facts = new LinkedHashSet<>();
        for (var fact : analysis.getVerifiedFacts()) {
          facts.add(
              new FactInput(
                  fact.getField(), fact.getValue(), fact.getSourceType(), fact.isVerified()));
        }
        context.put(
            "caseAnalysisResult",
            new AnalysisInput(
                analysis.getSummary(), List.copyOf(facts), analysis.getUncertainties()));
      }
      var policy = request.getPolicyReviewResult();
      if (policy != null) {
        // 적용 가능하거나 조건 확인이 필요한 검토만 조항 ID에 연결한다.
        Map<String, ClauseReview> reviewsByChunkId = new LinkedHashMap<>();
        for (var review : policy.getReviews()) {
          if (review.getChunkId() == null
              || (review.getApplicability() != PolicyApplicability.APPLICABLE
                  && review.getApplicability() != PolicyApplicability.UNCERTAIN)) {
            continue;
          }
          reviewsByChunkId.putIfAbsent(review.getChunkId(), review);
        }

        // 원래 조항 순서를 유지하고 동일한 내용은 한 번만 전달한다.
        Set<PolicyInput> policyInputs = new LinkedHashSet<>();
        for (var clause : policy.getClauses()) {
          var review = reviewsByChunkId.get(clause.getChunkId());
          if (review == null) {
            continue;
          }
          policyInputs.add(
              new PolicyInput(
                  clause.getPolicyName(),
                  clause.getOriginalTextEn(),
                  review.getApplicability(),
                  review.getReason(),
                  review.getMissingInformation()));
        }
        context.put("policyClauses", List.copyOf(policyInputs));
      }
      context.put("purpose", request.getPurpose());
      context.put("language", request.getLanguage());
      context.put("attachmentCount", request.getAttachmentEvidenceIds().size());
      return context;
    }
  }

  /** 도구 실행 한 건의 검증된 입력과 생성 결과를 보관합니다. */
  public static final class DraftGeneration {
    private final EmailDraftRequest request;
    private EmailDraftResult result;

    private DraftGeneration(EmailDraftRequest request) {
      this.request = request;
    }

    public Map<String, Object> context() {
      return Map.of(DRAFT_GENERATION_CONTEXT_KEY, this);
    }

    public EmailDraftResult getResult() {
      return result;
    }
  }

  public static void validateRequest(EmailDraftRequest request) {
    if (request == null
        || request.getCaseContext() == null
        || request.getExecutionContext() == null
        || request.getExecutionContext().getCaseId() == null) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
  }

  private static void validateDraftContent(DraftContent draft) {
    if (draft == null
        || !StringUtils.hasText(draft.subject())
        || !StringUtils.hasText(draft.body())) {
      throw new BusinessException(ErrorCode.EMAIL_DRAFT_GENERATION_FAILED);
    }
  }
}
