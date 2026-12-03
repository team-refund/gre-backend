package com.teamrefund.gre.ai;

import com.teamrefund.gre.ai.email.EmailDraftRequest;
import com.teamrefund.gre.ai.email.EmailDraftResult;
import com.teamrefund.gre.ai.email.SummaryExtractor;
import com.teamrefund.gre.ai.orchestrator.AgentResultStatus;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.exception.ErrorCode;
import com.teamrefund.gre.tool.email.DraftGeneration;
import com.teamrefund.gre.tool.email.EmailDraftGenerationTool;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

/** 사건 정보를 바탕으로 이메일 초안 작업을 실행합니다. */
@Component
public class EmailDraftAgent {
  private final ChatClient chatClient;
  private final EmailDraftGenerationTool draftGenerationTool;
  private final JsonMapper jsonMapper;
  private final String revisionPrompt;
  private final BeanOutputConverter<RevisionChanges> revisionConverter =
      new BeanOutputConverter<>(RevisionChanges.class);

  public EmailDraftAgent(
      ChatClient.Builder chatClientBuilder,
      EmailDraftGenerationTool draftGenerationTool,
      JsonMapper jsonMapper)
      throws IOException {
    this.chatClient = chatClientBuilder.build();
    this.draftGenerationTool = draftGenerationTool;
    this.jsonMapper = jsonMapper;
    this.revisionPrompt =
        new ClassPathResource("prompts/email-draft-revise.md")
            .getContentAsString(StandardCharsets.UTF_8);
  }

  // ==================== 운영 진입점 · 최초 초안 생성 ====================

  /** 오케스트레이터의 최초 초안 요청을 받아 초안 생성 도구를 실행합니다. */
  public EmailDraftResult run(EmailDraftRequest request) {
    var generation = new DraftGeneration(request);
    // 실행별 입력과 결과를 ToolContext로 공유하고, 같은 실행의 중복 생성은 도구에서 방지한다.
    chatClient
        .prompt()
        .options(OpenAiChatOptions.builder().toolChoice("required").parallelToolCalls(false))
        .tools(draftGenerationTool)
        .toolContext(generation.context())
        .user("이메일 초안을 생성하기 위해 generate 도구를 한 번 호출하세요.")
        .call()
        .chatResponse();
    if (generation.getResult() == null) {
      throw new BusinessException(ErrorCode.EMAIL_DRAFT_GENERATION_FAILED);
    }
    return generation.getResult();
  }

  // ==================== 운영 진입점 · 이메일 개정 스트리밍 ====================

  /** 사건 맥락을 참고해 초안 수정 요약은 실시간 스트리밍하고 완료 시 최종 수정안을 반환합니다. */
  public Flux<RevisionStreamEvent> reviseStream(
      EmailDraftRequest draftContext,
      String currentSubject,
      String currentBody,
      String instructions) {
    if (draftContext == null
        || draftContext.getCaseContext() == null
        || draftContext.getExecutionContext() == null
        || draftContext.getExecutionContext().getCaseId() == null) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }

    // 구독마다 프롬프트와 누적 상태를 만들고, 구성 중 오류도 스트림으로 전달한다.
    return Flux.defer(
        () -> {
          var facts = draftContext.getCaseContext();
          Map<String, Object> input = new LinkedHashMap<>();
          input.put("currentSubject", currentSubject);
          input.put("currentBody", currentBody);
          input.put("instructions", instructions);
          input.put("language", draftContext.getLanguage());
          input.put("purpose", draftContext.getPurpose());
          input.put("merchantName", facts.getMerchantName());
          input.put("orderNumber", facts.getOrderNumber());
          input.put("purchasedAt", facts.getPurchasedAt());
          input.put("paymentAmountKrw", facts.getPaymentAmountKrw());
          input.put("requestedResolution", facts.getRequestedResolution());
          // 저장된 정책 검토 결과를 재사용한다. 개정 중 새 정책 검색은 수행하지 않는다.
          if (draftContext.getPolicyReviewResult() != null) {
            input.put("policyReviewResult", draftContext.getPolicyReviewResult());
          }
          String userPrompt =
              jsonMapper.writeValueAsString(input) + "\n\n" + revisionConverter.getFormat();

          // 최종 변환을 위해 전체 JSON을 누적하면서 summary 문자열만 먼저 전달한다.
          var rawResponse = new StringBuilder();
          var extractor = new SummaryExtractor();
          Flux<RevisionStreamEvent> deltas =
              chatClient.prompt().system(revisionPrompt).user(userPrompt).stream()
                  .content()
                  .handle(
                      (chunk, sink) -> {
                        rawResponse.append(chunk);
                        String delta = extractor.append(chunk);
                        if (!delta.isEmpty()) {
                          sink.next(new RevisionStreamEvent(delta, null));
                        }
                      });
          // 모델 응답이 정상 종료된 뒤 전체 JSON을 변환한다. 오류 시 최종 결과는 만들지 않는다.
          Mono<RevisionStreamEvent> completion =
              Mono.fromSupplier(
                  () -> {
                    String response = rawResponse.toString();
                    RevisionChanges changes =
                        StringUtils.hasText(response) ? revisionConverter.convert(response) : null;
                    if (changes == null) {
                      throw new BusinessException(ErrorCode.EMAIL_DRAFT_GENERATION_FAILED);
                    }

                    boolean clarificationRequired = changes.clarificationRequired();
                    // 확인 질문이 필요하거나 교체 값이 비어 있으면 사용자가 편집한 원문을 보존한다.
                    String subject =
                        !clarificationRequired && StringUtils.hasText(changes.subjectReplacement())
                            ? changes.subjectReplacement()
                            : currentSubject;
                    String body =
                        !clarificationRequired && StringUtils.hasText(changes.bodyReplacement())
                            ? changes.bodyReplacement()
                            : currentBody;

                    String summary =
                        clarificationRequired && !StringUtils.hasText(changes.summary())
                            ? "어떤 부분을 어떻게 수정할지 다시 알려 주세요."
                            : changes.summary();
                    var result =
                        new EmailDraftResult(
                            draftContext.getExecutionContext().getCaseId(),
                            AgentResultStatus.COMPLETED,
                            draftContext.getPurpose(),
                            draftContext.getRecipientEmail(),
                            subject,
                            body,
                            draftContext.getAttachmentEvidenceIds(),
                            summary,
                            clarificationRequired || changes.missingInformation() == null
                                ? List.of()
                                : changes.missingInformation(),
                            null);
                    result.setClarificationRequired(clarificationRequired);
                    return new RevisionStreamEvent(null, result);
                  });
          return deltas.concatWith(completion);
        });
  }

  // ==================== 스트림 이벤트 · 모델 응답 형식 ====================

  public record RevisionStreamEvent(String delta, EmailDraftResult result) {}

  private record RevisionChanges(
      String summary,
      String subjectReplacement,
      String bodyReplacement,
      List<String> missingInformation,
      boolean clarificationRequired) {}
}
