package com.teamrefund.gre.service.gmail;

import com.teamrefund.gre.dto.query.email.EmailDraftRow;
import com.teamrefund.gre.dto.query.gmail.GmailReplyTarget;
import com.teamrefund.gre.entity.gmail.GmailConnection;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.exception.ErrorCode;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;

@Service
public class GmailSendService {
  private static final Pattern MESSAGE_ID = Pattern.compile("<[^<>\\s@]+@[^<>\\s@]+>");
  private final GmailAccessTokenService tokens;
  private final GmailMimeMessageEncoder encoder;
  private final RestClient gmail;

  public GmailSendService(
      GmailAccessTokenService tokens,
      GmailMimeMessageEncoder encoder,
      @Qualifier("gmailApiClient") RestClient gmail) {
    this.tokens = tokens;
    this.encoder = encoder;
    this.gmail = gmail;
  }

  /** 선점한 Gmail 연결로 MIME 메시지를 발송하고 Google이 반환한 메시지와 스레드 ID를 반환합니다. */
  public SentMessage send(
      String loginId,
      GmailConnection expectedConnection,
      EmailDraftRow draft,
      List<EmailDraftRow.Attachment> attachments,
      String messageIdHeader) {
    return send(loginId, expectedConnection, draft, attachments, messageIdHeader, null);
  }

  public SentMessage send(
      String loginId,
      GmailConnection expectedConnection,
      EmailDraftRow draft,
      List<EmailDraftRow.Attachment> attachments,
      String messageIdHeader,
      GmailReplyTarget replyTarget) {
    var accessToken = tokens.getComposeTokenForConnection(loginId, expectedConnection);
    var reply = replyTarget == null ? null : loadReplyHeaders(accessToken, replyTarget);
    var raw =
        encoder.encode(
            draft.getRecipientEmail(),
            reply == null ? draft.getSubject() : reply.subject(),
            draft.getBody(),
            expectedConnection.getGoogleEmail(),
            messageIdHeader,
            attachments,
            reply == null ? null : reply.parentMessageId(),
            reply == null ? null : reply.references());
    try {
      var response =
          gmail
              .post()
              .uri("/gmail/v1/users/me/messages/send")
              .headers(headers -> headers.setBearerAuth(accessToken))
              .contentType(MediaType.APPLICATION_JSON)
              .body(
                  replyTarget == null
                      ? Map.of("raw", raw)
                      : Map.of("raw", raw, "threadId", replyTarget.threadId()))
              .retrieve()
              .body(JsonNode.class);
      var id = response == null ? null : response.path("id").asString(null);
      var threadId = response == null ? null : response.path("threadId").asString(null);
      if (id == null
          || id.isBlank()
          || threadId == null
          || threadId.isBlank()
          || (replyTarget != null && !replyTarget.threadId().equals(threadId))) {
        throw new BusinessException(ErrorCode.EMAIL_SEND_UNCONFIRMED);
      }
      return new SentMessage(id, threadId, reply == null ? null : reply.subject());
    } catch (RestClientResponseException exception) {
      int status = exception.getStatusCode().value();
      if (status == 401) {
        throw new BusinessException(ErrorCode.GMAIL_REAUTH_REQUIRED);
      }
      if (status == 400 || status == 403 || status == 404) {
        throw new BusinessException(ErrorCode.EMAIL_SEND_FAILED);
      }
      throw new BusinessException(ErrorCode.EMAIL_SEND_UNCONFIRMED);
    } catch (RestClientException exception) {
      throw new BusinessException(ErrorCode.EMAIL_SEND_UNCONFIRMED);
    }
  }

  private ReplyHeaders loadReplyHeaders(String accessToken, GmailReplyTarget target) {
    JsonNode message;
    try {
      message =
          gmail
              .get()
              .uri(
                  builder ->
                      builder
                          .path("/gmail/v1/users/me/messages/{id}")
                          .queryParam("format", "metadata")
                          .queryParam("metadataHeaders", "Message-ID", "References", "Subject")
                          .build(target.messageId()))
              .headers(headers -> headers.setBearerAuth(accessToken))
              .retrieve()
              .body(JsonNode.class);
    } catch (RestClientResponseException exception) {
      throw new BusinessException(
          exception.getStatusCode().value() == 401
              ? ErrorCode.GMAIL_REAUTH_REQUIRED
              : ErrorCode.GMAIL_SEARCH_FAILED);
    } catch (RestClientException exception) {
      throw new BusinessException(ErrorCode.GMAIL_SEARCH_FAILED);
    }
    if (message == null
        || !target.threadId().equals(message.path("threadId").asString(null))
        || !target.messageId().equals(message.path("id").asString(null))) {
      throw new BusinessException(ErrorCode.GMAIL_SEARCH_FAILED);
    }
    var headers = message.path("payload").path("headers");
    var parent = readHeader(headers, "Message-ID").strip();
    var subject = readHeader(headers, "Subject").replaceAll("[\\r\\n]+[ \\t]*", " ").strip();
    if (!MESSAGE_ID.matcher(parent).matches() || parent.length() > 255 || subject.length() > 500) {
      throw new BusinessException(ErrorCode.EMAIL_SEND_FAILED);
    }
    var references =
        MESSAGE_ID
            .matcher(readHeader(headers, "References"))
            .results()
            .map(java.util.regex.MatchResult::group)
            .filter(id -> id.length() <= 255 && !parent.equals(id))
            .limit(12)
            .collect(java.util.stream.Collectors.joining(" "));
    return new ReplyHeaders(
        subject, parent, references.isEmpty() ? parent : references + " " + parent);
  }

  private String readHeader(JsonNode headers, String name) {
    for (var header : headers) {
      if (name.equalsIgnoreCase(header.path("name").asString())) {
        return header.path("value").asString("");
      }
    }
    return "";
  }

  private record ReplyHeaders(String subject, String parentMessageId, String references) {}

  public record SentMessage(String messageId, String threadId, String replySubject) {
    public SentMessage(String messageId, String threadId) {
      this(messageId, threadId, null);
    }
  }
}
