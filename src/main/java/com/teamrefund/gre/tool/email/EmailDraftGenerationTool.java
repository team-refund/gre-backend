package com.teamrefund.gre.tool.email;

import com.teamrefund.gre.ai.email.EmailDraftRequest;
import com.teamrefund.gre.ai.email.EmailDraftResult;
import com.teamrefund.gre.ai.orchestrator.AgentResultStatus;
import com.teamrefund.gre.ai.policy.ClauseReview;
import com.teamrefund.gre.ai.policy.PolicyApplicability;
import com.teamrefund.gre.ai.policy.PolicyReviewResult;
import com.teamrefund.gre.ai.review.CaseReviewResult;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.exception.ErrorCode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.Getter;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** 사건 정보를 바탕으로 최초 이메일 초안을 생성합니다. */
@Component
public class EmailDraftGenerationTool {
  private static final String DRAFT_GENERATION = "draftGeneration";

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

  @Tool(description = "현재 사건의 분석과 정책 검토 결과로 최초 이메일 초안을 생성합니다.", returnDirect = true)
  public EmailDraftResult generate(ToolContext context) {
    var generation = (DraftGeneration) context.getContext().get(DRAFT_GENERATION);
    if (generation.result == null) {
      var draft = callModel(PromptInput.from(generation.request));
      validateDraftContent(draft);
      generation.result = toResult(generation.request, draft);
    }
    return generation.result;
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
        emptyIfNull(draft.missingInformation()),
        null);
  }

  private record DraftContent(
      String subject, String body, String summary, List<String> missingInformation) {}

  private static boolean isBlank(String value) {
    return value == null || value.isBlank();
  }

  private static <T> List<T> emptyIfNull(List<T> items) {
    return items == null ? List.of() : items;
  }

  public static final class DraftGeneration {
    private final EmailDraftRequest request;
    @Getter private EmailDraftResult result;

    public DraftGeneration(EmailDraftRequest request) {
      validateRequest(request);
      this.request = request;
    }

    public Map<String, Object> context() {
      return Map.of(DRAFT_GENERATION, this);
    }
  }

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
        context.put("caseAnalysisResult", selectCaseAnalysis(analysis));
      }
      var policy = request.getPolicyReviewResult();
      if (policy != null) {
        context.put("policyClauses", selectApplicableClauses(policy));
      }
      context.put("purpose", request.getPurpose());
      context.put("language", request.getLanguage());
      context.put("attachmentCount", emptyIfNull(request.getAttachmentEvidenceIds()).size());
      return context;
    }

    // 출처가 있는 진술과 검증 여부를 함께 전달해 사실과 당사자 주장을 구분할 수 있게 합니다.
    private static AnalysisInput selectCaseAnalysis(CaseReviewResult analysis) {
      Set<FactInput> facts = new LinkedHashSet<>();
      for (var fact : emptyIfNull(analysis.getVerifiedFacts())) {
        facts.add(
            new FactInput(
                fact.getField(), fact.getValue(), fact.getSourceType(), fact.isVerified()));
      }
      return new AnalysisInput(
          analysis.getSummary(), List.copyOf(facts), emptyIfNull(analysis.getUncertainties()));
    }

    private static List<PolicyInput> selectApplicableClauses(PolicyReviewResult policy) {
      Map<String, ClauseReview> relevantReviews = new LinkedHashMap<>();
      for (var review : emptyIfNull(policy.getReviews())) {
        if ((review.getApplicability() == PolicyApplicability.APPLICABLE
                || review.getApplicability() == PolicyApplicability.UNCERTAIN)
            && review.getChunkId() != null) {
          relevantReviews.putIfAbsent(review.getChunkId(), review);
        }
      }
      Set<PolicyInput> clauses = new LinkedHashSet<>();
      for (var clause : emptyIfNull(policy.getClauses())) {
        var review = relevantReviews.get(clause.getChunkId());
        if (review != null) {
          clauses.add(
              new PolicyInput(
                  clause.getPolicyName(),
                  clause.getOriginalTextEn(),
                  review.getApplicability(),
                  review.getReason(),
                  review.getMissingInformation()));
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

    private record AnalysisInput(
        String summary, List<FactInput> facts, List<String> uncertainties) {}

    private record FactInput(String field, String value, String sourceType, boolean verified) {}

    private record PolicyInput(
        String policyName,
        String originalTextEn,
        PolicyApplicability applicability,
        String reason,
        String missingInformation) {}
  }
}
