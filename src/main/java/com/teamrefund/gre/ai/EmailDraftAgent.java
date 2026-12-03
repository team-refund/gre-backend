package com.teamrefund.gre.ai;

import com.teamrefund.gre.ai.email.EmailDraftRequest;
import com.teamrefund.gre.ai.email.EmailDraftResult;
import com.teamrefund.gre.ai.orchestrator.AgentExecutionContext;
import com.teamrefund.gre.ai.orchestrator.AgentResultStatus;
import com.teamrefund.gre.ai.orchestrator.OrchestratorState;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.exception.ErrorCode;
import com.teamrefund.gre.tool.email.EmailDraftGenerationTool;
import com.teamrefund.gre.tool.email.EmailDraftGenerationTool.DraftGeneration;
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

  /** 오케스트레이터의 최초 초안 요청을 받아 초안 생성 도구를 실행합니다. */
  public EmailDraftResult run(EmailDraftRequest request) {
    var generation = new DraftGeneration(request);
    try {
      chatClient
          .prompt()
          .options(OpenAiChatOptions.builder().toolChoice("required").parallelToolCalls(false))
          .tools(draftGenerationTool)
          .toolContext(generation.context())
          .user("이메일 초안을 생성하기 위해 generate 도구를 한 번 호출하세요.")
          .call()
          .chatResponse();
    } catch (BusinessException failure) {
      throw failure;
    } catch (RuntimeException cause) {
      var failure = new BusinessException(ErrorCode.EMAIL_DRAFT_GENERATION_FAILED);
      failure.initCause(cause);
      throw failure;
    }
    if (generation.getResult() == null) {
      throw new BusinessException(ErrorCode.EMAIL_DRAFT_GENERATION_FAILED);
    }
    return generation.getResult();
  }

  /** 사건 맥락을 참고해 편집 중인 초안에 사용자의 수정 지시를 반영합니다. */
  public EmailDraftResult revise(
      EmailDraftRequest draftContext,
      String currentSubject,
      String currentBody,
      String instructions) {
    return reviseStream(draftContext, currentSubject, currentBody, instructions)
        .filter(event -> event.result() != null)
        .map(RevisionStreamEvent::result)
        .blockLast();
  }

  /** 사건 맥락을 참고해 초안 수정 요약은 실시간 스트리밍하고 완료 시 최종 수정안을 반환합니다. */
  public Flux<RevisionStreamEvent> reviseStream(
      EmailDraftRequest draftContext,
      String currentSubject,
      String currentBody,
      String instructions) {
    if (draftContext == null
        || draftContext.getCaseContext() == null
        || draftContext.getExecutionContext() == null
        || draftContext.getExecutionContext().getCaseId() == null
        || isBlank(instructions)) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }

    String userPrompt =
        buildRevisionPrompt(draftContext, currentSubject, currentBody, instructions);
    return Flux.defer(
        () -> {
          var rawResponse = new StringBuilder();
          var extractor = new SummaryExtractor();
          Flux<RevisionStreamEvent> deltas =
              chatClient.prompt().system(revisionPrompt).user(userPrompt).stream()
                  .content()
                  .handle(
                      (chunk, sink) -> {
                        if (chunk == null || chunk.isEmpty()) {
                          return;
                        }
                        rawResponse.append(chunk);
                        String delta = extractor.append(chunk);
                        if (!delta.isEmpty()) {
                          sink.next(new RevisionStreamEvent(delta, null));
                        }
                      });
          Mono<RevisionStreamEvent> completion =
              Mono.fromSupplier(
                  () ->
                      new RevisionStreamEvent(
                          null,
                          toRevisionResult(
                              draftContext, currentSubject, currentBody, rawResponse.toString())));
          return deltas
              .concatWith(completion)
              .onErrorMap(
                  cause -> {
                    if (cause instanceof BusinessException failure) {
                      return failure;
                    }
                    var failure = new BusinessException(ErrorCode.EMAIL_DRAFT_GENERATION_FAILED);
                    failure.initCause(cause);
                    return failure;
                  });
        });
  }

  private String buildRevisionPrompt(
      EmailDraftRequest request, String currentSubject, String currentBody, String instructions) {
    var facts = request.getCaseContext();
    Map<String, Object> input = new LinkedHashMap<>();
    input.put("currentSubject", currentSubject);
    input.put("currentBody", currentBody);
    input.put("instructions", instructions);
    input.put("language", request.getLanguage());
    input.put("purpose", request.getPurpose());
    input.put("merchantName", facts.getMerchantName());
    input.put("orderNumber", facts.getOrderNumber());
    input.put("purchasedAt", facts.getPurchasedAt());
    input.put("paymentAmountKrw", facts.getPaymentAmountKrw());
    input.put("requestedResolution", facts.getRequestedResolution());
    if (request.getPolicyReviewResult() != null) {
      input.put("policyReviewResult", request.getPolicyReviewResult());
    }
    try {
      return jsonMapper.writeValueAsString(input) + "\n\n" + revisionConverter.getFormat();
    } catch (RuntimeException cause) {
      var failure = new BusinessException(ErrorCode.EMAIL_DRAFT_GENERATION_FAILED);
      failure.initCause(cause);
      throw failure;
    }
  }

  private EmailDraftResult toRevisionResult(
      EmailDraftRequest draftContext,
      String currentSubject,
      String currentBody,
      String rawResponse) {
    RevisionChanges changes = isBlank(rawResponse) ? null : revisionConverter.convert(rawResponse);
    if (changes == null) {
      throw new BusinessException(ErrorCode.EMAIL_DRAFT_GENERATION_FAILED);
    }

    boolean clarificationRequired = changes.clarificationRequired();
    String subject = currentSubject;
    String body = currentBody;
    if (!clarificationRequired) {
      subject =
          isBlank(changes.subjectReplacement()) ? currentSubject : changes.subjectReplacement();
      body = isBlank(changes.bodyReplacement()) ? currentBody : changes.bodyReplacement();
      if (isBlank(subject) || isBlank(body)) {
        throw new BusinessException(ErrorCode.EMAIL_DRAFT_GENERATION_FAILED);
      }
    }

    String summary =
        clarificationRequired && isBlank(changes.summary())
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
    return result;
  }

  private static boolean isBlank(String value) {
    return value == null || value.isBlank();
  }

  public record RevisionStreamEvent(String delta, EmailDraftResult result) {}

  private record RevisionChanges(
      String summary,
      String subjectReplacement,
      String bodyReplacement,
      List<String> missingInformation,
      boolean clarificationRequired) {}

  private static final class SummaryExtractor {
    private static final String TARGET_KEY = "\"summary\"";

    private enum State {
      WAIT_KEY,
      WAIT_COLON,
      WAIT_VALUE_QUOTE,
      IN_VALUE,
      DONE
    }

    private State state = State.WAIT_KEY;
    private final StringBuilder keyBuffer = new StringBuilder();
    private final StringBuilder unicodeBuffer = new StringBuilder(4);
    private boolean escaping;
    private int unicodeRemaining;

    String append(String chunk) {
      if (state == State.DONE) {
        return "";
      }
      var out = new StringBuilder();
      for (int i = 0; i < chunk.length(); i++) {
        char ch = chunk.charAt(i);
        switch (state) {
          case WAIT_KEY -> {
            keyBuffer.append(ch);
            if (keyBuffer.length() > TARGET_KEY.length()) {
              keyBuffer.deleteCharAt(0);
            }
            if (keyBuffer.length() == TARGET_KEY.length()
                && keyBuffer.toString().equals(TARGET_KEY)) {
              state = State.WAIT_COLON;
              keyBuffer.setLength(0);
            }
          }
          case WAIT_COLON -> {
            if (ch == ':') {
              state = State.WAIT_VALUE_QUOTE;
            } else if (!Character.isWhitespace(ch)) {
              state = State.WAIT_KEY;
              keyBuffer.append(ch);
            }
          }
          case WAIT_VALUE_QUOTE -> {
            if (ch == '"') {
              state = State.IN_VALUE;
            } else if (!Character.isWhitespace(ch)) {
              state = State.DONE;
            }
          }
          case IN_VALUE -> consumeValueChar(ch, out);
          case DONE -> {
            return out.toString();
          }
        }
      }
      return out.toString();
    }

    private void consumeValueChar(char ch, StringBuilder out) {
      if (unicodeRemaining > 0) {
        unicodeBuffer.append(ch);
        unicodeRemaining--;
        if (unicodeRemaining == 0) {
          try {
            out.append((char) Integer.parseInt(unicodeBuffer.toString(), 16));
          } catch (NumberFormatException ignored) {
            out.append("\\u").append(unicodeBuffer);
          }
          unicodeBuffer.setLength(0);
        }
        return;
      }
      if (escaping) {
        escaping = false;
        switch (ch) {
          case 'n' -> out.append('\n');
          case 'r' -> out.append('\r');
          case 't' -> out.append('\t');
          case 'b' -> out.append('\b');
          case 'f' -> out.append('\f');
          case '"', '\\', '/' -> out.append(ch);
          case 'u' -> {
            unicodeRemaining = 4;
            unicodeBuffer.setLength(0);
          }
          default -> out.append(ch);
        }
        return;
      }
      if (ch == '\\') {
        escaping = true;
      } else if (ch == '"') {
        state = State.DONE;
      } else {
        out.append(ch);
      }
    }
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
        state.getCaseReviewResult(),
        state.getPolicyReviewResult(),
        purpose,
        recipientEmail,
        language,
        attachmentEvidenceIds);
  }
}
