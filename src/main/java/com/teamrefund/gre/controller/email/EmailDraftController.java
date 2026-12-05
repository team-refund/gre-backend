package com.teamrefund.gre.controller.email;

import com.teamrefund.gre.dto.query.email.EmailDraftDetailResult;
import com.teamrefund.gre.dto.request.email.EmailDraftContentRequest;
import com.teamrefund.gre.dto.request.email.EmailDraftRevisionRequest;
import com.teamrefund.gre.dto.request.email.EmailDraftTranslationRequest;
import com.teamrefund.gre.dto.request.email.EmailSendRequest;
import com.teamrefund.gre.dto.response.email.DraftApprovalResponse;
import com.teamrefund.gre.dto.response.email.EmailDraftMessageResponse;
import com.teamrefund.gre.dto.response.email.EmailDraftResponse;
import com.teamrefund.gre.dto.response.email.EmailDraftRevisionResponse;
import com.teamrefund.gre.dto.response.email.EmailDraftTranslationResponse;
import com.teamrefund.gre.dto.response.email.EmailReplyThreadResponse;
import com.teamrefund.gre.dto.response.email.EmailSendAttemptResponse;
import com.teamrefund.gre.entity.email.EmailDraftStatus;
import com.teamrefund.gre.entity.email.EmailSendStatus;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.exception.ErrorCode;
import com.teamrefund.gre.service.email.EmailDraftMessageService;
import com.teamrefund.gre.service.email.EmailDraftQueryService;
import com.teamrefund.gre.service.email.EmailDraftRevisionService;
import com.teamrefund.gre.service.email.EmailDraftSendService;
import com.teamrefund.gre.service.email.EmailDraftTransactionService;
import com.teamrefund.gre.service.email.EmailDraftTranslateService;
import jakarta.validation.Valid;
import java.security.Principal;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

@RestController
@RequestMapping("/api/email-drafts")
@RequiredArgsConstructor
public class EmailDraftController {
  private final EmailDraftQueryService draftQueryService;
  private final EmailDraftTransactionService draftTransactionService;
  private final EmailDraftSendService sendService;
  private final EmailDraftRevisionService revisionService;
  private final EmailDraftTranslateService draftTranslationService;
  private final EmailDraftMessageService messageService;
  private final JsonMapper jsonMapper;

  // 최신 이메일 초안의 상세 정보와 미리보기를 조회합니다.
  @GetMapping("/{draftId}")
  public EmailDraftResponse getDraft(Principal principal, @PathVariable("draftId") Long draftId) {
    var details = draftQueryService.getDraft(principal.getName(), draftId);
    return toDraftResponse(details);
  }

  // 현재 이메일 초안의 내용을 직접 수정합니다.
  @PutMapping("/{draftId}")
  public EmailDraftResponse updateDraft(
      Principal principal,
      @PathVariable("draftId") long draftId,
      @Valid @RequestBody EmailDraftContentRequest request) {
    var details = draftTransactionService.updateDraft(principal.getName(), draftId, request);
    return toDraftResponse(details);
  }

  // 현재 편집 내용에 AI 수정 지시를 반영한 초안을 NDJSON 스트림으로 반환합니다.
  @PostMapping(value = "/{draftId}/messages", produces = MediaType.APPLICATION_NDJSON_VALUE)
  public Flux<String> createMessage(
      Principal principal,
      @PathVariable("draftId") long draftId,
      @Valid @RequestBody EmailDraftRevisionRequest request) {
    return revisionService
        .reviseDraftStream(principal.getName(), draftId, request)
        .map(
            chunk -> {
              if (chunk.result() == null) {
                return toNdjsonLine(Map.of("type", "delta", "delta", chunk.delta()));
              }
              var result = chunk.result();
              var draft = result.getDraft();
              var response =
                  new EmailDraftRevisionResponse(
                      result.getAssistantMessageId(),
                      draft.getSubject(),
                      draft.getBody(),
                      draft.getSummary(),
                      draft.getMissingInformation(),
                      draft.isClarificationRequired());
              return toNdjsonLine(Map.of("type", "done", "result", response));
            })
        .onErrorResume(
            error -> {
              String message =
                  error instanceof BusinessException ex
                      ? ex.getErrorCode().getMessage()
                      : ErrorCode.EMAIL_DRAFT_GENERATION_FAILED.getMessage();
              return Mono.just(toNdjsonLine(Map.of("type", "error", "message", message)));
            });
  }

  private String toNdjsonLine(Map<String, Object> payload) {
    return jsonMapper.writeValueAsString(payload) + "\n";
  }

  // 이메일 초안 작성 대화 이력 전체를 조회합니다.
  @GetMapping("/{draftId}/messages")
  public List<EmailDraftMessageResponse> listMessages(
      Principal principal, @PathVariable("draftId") long draftId) {
    return messageService.listMessages(principal.getName(), draftId).stream()
        .map(EmailDraftMessageResponse::new)
        .toList();
  }

  // 현재 내용을 저장하고 초안을 승인합니다.
  @PostMapping("/{draftId}/approve")
  public DraftApprovalResponse approveDraft(
      Principal principal,
      @PathVariable("draftId") Long draftId,
      @Valid @RequestBody(required = false) EmailDraftContentRequest request) {
    var savedAt = draftTransactionService.approveDraft(principal.getName(), draftId, request);
    return new DraftApprovalResponse(draftId, EmailDraftStatus.FINALIZED, savedAt);
  }

  @PostMapping("/{draftId}/reopen")
  public EmailDraftResponse reopenDraft(
      Principal principal, @PathVariable("draftId") long draftId) {
    var details = draftTransactionService.reopenDraft(principal.getName(), draftId);
    return toDraftResponse(details);
  }

  @PostMapping("/{draftId}/translation")
  public EmailDraftTranslationResponse translateDraft(
      Principal principal,
      @PathVariable("draftId") long draftId,
      @Valid @RequestBody EmailDraftTranslationRequest request) {
    draftQueryService.getDraft(principal.getName(), draftId);
    return draftTranslationService.translateDraft(request);
  }

  // 승인된 초안의 Gmail 발송을 요청합니다.
  @PostMapping("/{draftId}/send")
  public ResponseEntity<EmailSendAttemptResponse> sendDraft(
      Principal principal,
      @PathVariable("draftId") Long draftId,
      @Valid @RequestBody(required = false) EmailSendRequest request) {
    var key = request == null ? null : request.getRequestKey();
    var attempt =
        sendService.send(
            principal.getName(),
            draftId,
            key == null || key.isBlank() ? null : key,
            request == null ? null : request.getReplyThreadId(),
            request == null ? null : request.getRetryAttemptCount());
    var status =
        attempt.getStatus() == EmailSendStatus.SENDING ? HttpStatus.ACCEPTED : HttpStatus.OK;
    return ResponseEntity.status(status).body(new EmailSendAttemptResponse(attempt));
  }

  @GetMapping("/{draftId}/reply-threads")
  public EmailReplyThreadResponse.Page listReplyThreads(
      Principal principal,
      @PathVariable("draftId") long draftId,
      @RequestParam(name = "page", defaultValue = "0") int page) {
    var result = draftQueryService.listReplyThreads(principal.getName(), draftId, page);
    var items =
        result.items().stream()
            .map(
                item ->
                    new EmailReplyThreadResponse(
                        item.threadId(), item.subject(), item.sender(), item.occurredAt()))
            .toList();
    return new EmailReplyThreadResponse.Page(items, page, result.hasNext());
  }

  // 이메일 발송 시도와 상태를 조회합니다.
  @GetMapping("/{draftId}/send-attempts")
  public List<EmailSendAttemptResponse> listSendAttempts(
      Principal principal, @PathVariable("draftId") Long draftId) {
    var attempt = draftQueryService.getSendAttempt(principal.getName(), draftId);
    return attempt == null ? List.of() : List.of(new EmailSendAttemptResponse(attempt));
  }

  private EmailDraftResponse toDraftResponse(EmailDraftDetailResult details) {
    return new EmailDraftResponse(
        details.getDraft(), details.getAttachmentEvidenceIds(), details.getAvailableEvidences());
  }
}
