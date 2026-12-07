package com.teamrefund.gre.service.gmail;

import com.teamrefund.gre.dao.gmail.CaseEmailDao;
import com.teamrefund.gre.dto.query.gmail.CaseEmailSaveResult;
import com.teamrefund.gre.dto.query.gmail.GmailThreadMessage;
import com.teamrefund.gre.dto.query.gmail.GmailThreadSearchResult;
import com.teamrefund.gre.dto.query.gmail.GmailThreadSearchResult.ThreadSummary;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.exception.ErrorCode;
import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;

@Service
public class GmailThreadService {
  private static final String THREADS_PATH = "/gmail/v1/users/me/threads";
  private static final int PAGE_SIZE = 20;
  private static final int MAX_PAGE_TOKEN_LENGTH = 2048;
  private static final int MAX_SUBJECT_LENGTH = 500;
  private static final String MERCHANT_QUERY = "{from:%1$s to:%1$s cc:%1$s bcc:%1$s} -in:drafts";
  private static final Pattern SEARCHABLE_EMAIL = Pattern.compile("[a-z0-9._+%'-]+@[a-z0-9.-]+");
  private static final Pattern THREAD_ID = Pattern.compile("[a-zA-Z0-9_-]{1,255}");
  private static final Pattern SEARCHABLE_ORDER_NUMBER = Pattern.compile("[a-zA-Z0-9_-]{1,100}");

  private final GmailConnectionService connectionService;
  private final GmailAccessTokenService accessTokenService;
  private final CaseEmailDao caseEmailDao;
  private final CaseEmailStorageService storageService;
  private final RestClient gmailClient;

  public GmailThreadService(
      GmailConnectionService connectionService,
      GmailAccessTokenService accessTokenService,
      CaseEmailDao caseEmailDao,
      CaseEmailStorageService storageService,
      @Qualifier("gmailApiClient") RestClient gmailClient) {
    this.connectionService = connectionService;
    this.accessTokenService = accessTokenService;
    this.caseEmailDao = caseEmailDao;
    this.storageService = storageService;
    this.gmailClient = gmailClient;
  }

  /** 판매자와 주고받은 Gmail 스레드 요약과 다음 페이지 토큰을 조회합니다. */
  public GmailThreadSearchResult search(String loginId, String merchantEmail, String pageToken) {
    var email = validateMerchantEmail(merchantEmail);
    if (pageToken != null && pageToken.length() > MAX_PAGE_TOKEN_LENGTH) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
    var accessToken = accessTokenService.getReadToken(loginId);
    var page = fetchThreadPage(accessToken, MERCHANT_QUERY.formatted(email), pageToken);

    var threads = new ArrayList<ThreadSummary>();
    for (var thread : page.path("threads")) {
      threads.add(
          new ThreadSummary(requiredString(thread, "id"), thread.path("snippet").asString(null)));
    }
    return new GmailThreadSearchResult(
        List.copyOf(threads), page.path("nextPageToken").asString(null));
  }

  /** 사건 소유권과 판매자 주소를 확인하고 선택한 스레드와 메시지를 사건에 연결합니다. */
  public CaseEmailSaveResult save(
      String loginId, long caseId, String merchantEmail, String gmailThreadId) {
    return saveThread(loginId, caseId, merchantEmail, gmailThreadId, null, null);
  }

  public void saveSelectedReply(
      String loginId,
      long caseId,
      String merchantEmail,
      String gmailThreadId,
      String gmailMessageId,
      Instant outboundAt) {
    if (gmailMessageId == null || !THREAD_ID.matcher(gmailMessageId).matches()) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
    saveThread(loginId, caseId, merchantEmail, gmailThreadId, gmailMessageId, outboundAt);
  }

  private CaseEmailSaveResult saveThread(
      String loginId,
      long caseId,
      String merchantEmail,
      String gmailThreadId,
      String selectedMessageId,
      Instant outboundAt) {
    var email = validateMerchantEmail(merchantEmail);
    if (caseId <= 0 || gmailThreadId == null || !THREAD_ID.matcher(gmailThreadId).matches()) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
    var connection = connectionService.getConnection(loginId);
    if (!caseEmailDao.existsOwnedCase(caseId, connection.getUserId())) {
      throw new BusinessException(ErrorCode.FORBIDDEN);
    }
    var accessToken = accessTokenService.getReadToken(loginId);
    var thread = fetchThread(accessToken, gmailThreadId);
    if (!gmailThreadId.equals(requiredString(thread, "id"))) {
      throw new BusinessException(ErrorCode.GMAIL_SEARCH_FAILED);
    }
    var messages = readMessages(thread, email, connection.getGoogleEmail(), selectedMessageId);
    if (selectedMessageId != null) {
      messages =
          messages.stream()
              .filter(message -> "INBOUND".equals(message.getDirection()))
              .filter(message -> email.equalsIgnoreCase(message.getSenderEmail()))
              .filter(
                  message ->
                      outboundAt == null
                          || (message.getReceivedAt() != null
                              && message.getReceivedAt().isAfter(outboundAt)))
              .toList();
      if (messages.isEmpty()) {
        throw new BusinessException(ErrorCode.CASE_EMAIL_MESSAGE_NOT_FOUND);
      }
    }
    return storageService.save(caseId, connection, gmailThreadId, messages);
  }

  /** 새 스레드에서는 판매자, 주문번호, 발신 이후 수신 시각이 모두 맞는 메일만 연결합니다. */
  public void saveReplyFromAnotherThread(
      String loginId,
      long caseId,
      String merchantEmail,
      String orderNumber,
      String originalThreadId,
      Instant sentAt) {
    if (sentAt == null
        || orderNumber == null
        || !SEARCHABLE_ORDER_NUMBER.matcher(orderNumber).matches()) {
      return;
    }
    var email = validateMerchantEmail(merchantEmail);
    var connection = connectionService.getConnection(loginId);
    if (!caseEmailDao.existsOwnedCase(caseId, connection.getUserId())) {
      throw new BusinessException(ErrorCode.FORBIDDEN);
    }
    var token = accessTokenService.getReadToken(loginId);
    var query = "from:" + email + " \"" + orderNumber + "\" -in:drafts";
    var page = fetchThreadPage(token, query, null);
    var orderPattern =
        Pattern.compile(
            "(?<![a-zA-Z0-9_-])" + Pattern.quote(orderNumber) + "(?![a-zA-Z0-9_-])",
            Pattern.CASE_INSENSITIVE);
    String matchedThread = null;
    GmailThreadMessage matchedReply = null;
    for (var candidate : page.path("threads")) {
      var threadId = requiredString(candidate, "id");
      if (threadId.equals(originalThreadId)) {
        continue;
      }
      var thread = fetchThread(token, threadId);
      if (!threadId.equals(requiredString(thread, "id"))) {
        throw new BusinessException(ErrorCode.GMAIL_SEARCH_FAILED);
      }
      for (var message : readMessages(thread, email, connection.getGoogleEmail(), null)) {
        if ("INBOUND".equals(message.getDirection())
            && email.equalsIgnoreCase(message.getSenderEmail())
            && message.getReceivedAt() != null
            && message.getReceivedAt().isAfter(sentAt)
            && (orderPattern.matcher(java.util.Objects.toString(message.getSubject(), "")).find()
                || orderPattern.matcher(java.util.Objects.toString(message.getBody(), "")).find())
            && (matchedReply == null
                || message.getReceivedAt().isAfter(matchedReply.getReceivedAt()))) {
          matchedThread = threadId;
          matchedReply = message;
        }
      }
    }
    if (matchedReply != null) {
      storageService.save(caseId, connection, matchedThread, List.of(matchedReply));
    }
  }

  /** 검색어와 페이지 토큰을 사용해 Gmail 스레드 목록 한 페이지를 가져옵니다. */
  private JsonNode fetchThreadPage(String accessToken, String query, String pageToken) {
    return callGmail(
        () ->
            gmailClient
                .get()
                .uri(
                    builder -> {
                      builder
                          .path(THREADS_PATH)
                          .queryParam("maxResults", PAGE_SIZE)
                          .queryParam("q", "{query}");
                      var parameters = new HashMap<String, String>();
                      parameters.put("query", query);
                      if (pageToken != null && !pageToken.isBlank()) {
                        builder.queryParam("pageToken", "{pageToken}");
                        parameters.put("pageToken", pageToken);
                      }
                      return builder.build(parameters);
                    })
                .headers(headers -> headers.setBearerAuth(accessToken))
                .retrieve()
                .body(JsonNode.class));
  }

  /** 스레드 ID로 본문을 포함한 Gmail 스레드 상세 정보를 가져옵니다. */
  private JsonNode fetchThread(String accessToken, String gmailThreadId) {
    return callGmail(
        () ->
            gmailClient
                .get()
                .uri(
                    builder ->
                        builder
                            .path(THREADS_PATH + "/{id}")
                            .queryParam("format", "full")
                            .build(gmailThreadId))
                .headers(headers -> headers.setBearerAuth(accessToken))
                .retrieve()
                .body(JsonNode.class));
  }

  /** 임시 초안을 제외하고 메일 방향을 분류하며 판매자가 참여했는지 확인합니다. */
  private List<GmailThreadMessage> readMessages(
      JsonNode thread, String merchantEmail, String ownEmail, String selectedMessageId) {
    var messages = new ArrayList<GmailThreadMessage>();
    boolean hasMerchant = false;
    for (var message : thread.path("messages")) {
      if (hasLabel(message, "DRAFT")
          || (selectedMessageId != null
              && !selectedMessageId.equals(message.path("id").asString()))) {
        continue;
      }
      var payload = message.path("payload");
      var sender = addresses(payload, "From").stream().findFirst().orElse(null);
      if (sender == null || sender.length() > 320) {
        throw new BusinessException(ErrorCode.GMAIL_SEARCH_FAILED);
      }
      var recipients = getRecipients(payload);
      hasMerchant =
          hasMerchant
              || merchantEmail.equalsIgnoreCase(sender)
              || recipients.stream().anyMatch(merchantEmail::equalsIgnoreCase);
      var direction =
          hasLabel(message, "SENT") || sender.equalsIgnoreCase(ownEmail) ? "OUTBOUND" : "INBOUND";
      var date = message.path("internalDate").asLong(-1);
      messages.add(
          new GmailThreadMessage(
              requiredString(message, "id"),
              sender,
              recipients.isEmpty() ? null : String.join(", ", recipients),
              getSubject(payload),
              GmailThreadBody.readText(payload),
              direction,
              date >= 0 ? Instant.ofEpochMilli(date) : null));
    }
    if (selectedMessageId == null && !hasMerchant) {
      throw new BusinessException(ErrorCode.GMAIL_THREAD_MERCHANT_MISMATCH);
    }
    return List.copyOf(messages);
  }

  /** To, Cc, Bcc 헤더의 수신자 주소를 모읍니다. */
  private List<String> getRecipients(JsonNode payload) {
    var recipients = new ArrayList<>(addresses(payload, "To"));
    recipients.addAll(addresses(payload, "Cc"));
    recipients.addAll(addresses(payload, "Bcc"));
    return recipients;
  }

  /** 제목을 읽고 DB 컬럼 길이에 맞게 유니코드 문자 단위로 자릅니다. */
  private String getSubject(JsonNode payload) {
    var subject = header(payload, "Subject");
    if (subject == null || subject.codePointCount(0, subject.length()) <= MAX_SUBJECT_LENGTH) {
      return subject;
    }
    return subject.substring(0, subject.offsetByCodePoints(0, MAX_SUBJECT_LENGTH));
  }

  /** 지정한 헤더에서 이메일 주소를 파싱합니다. */
  private List<String> addresses(JsonNode payload, String name) {
    var value = header(payload, name);
    if (value == null || value.isBlank()) {
      return List.of();
    }
    try {
      return Arrays.stream(InternetAddress.parseHeader(value, false))
          .map(InternetAddress::getAddress)
          .filter(address -> address != null && !address.isBlank())
          .toList();
    } catch (AddressException exception) {
      throw new BusinessException(ErrorCode.GMAIL_SEARCH_FAILED);
    }
  }

  /** MIME 헤더 이름을 대소문자 구분 없이 찾아 값을 반환합니다. */
  static String header(JsonNode payload, String name) {
    for (var header : payload.path("headers")) {
      if (name.equalsIgnoreCase(header.path("name").asString(null))) {
        return header.path("value").asString(null);
      }
    }
    return null;
  }

  /** Gmail 메시지에 지정한 라벨이 붙어 있는지 확인합니다. */
  private boolean hasLabel(JsonNode message, String label) {
    for (var value : message.path("labelIds")) {
      if (label.equals(value.asString(null))) {
        return true;
      }
    }
    return false;
  }

  /** Gmail 검색에 사용할 판매자 이메일의 형식을 검증하고 정규화합니다. */
  private String validateMerchantEmail(String email) {
    if (email == null || email.length() > 254) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
    var normalized = email.strip().toLowerCase(Locale.ROOT);
    if (!SEARCHABLE_EMAIL.matcher(normalized).matches()) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
    try {
      new InternetAddress(normalized, true).validate();
    } catch (AddressException exception) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
    return normalized;
  }

  /** Gmail 응답에 비어 있지 않은 필수 문자열 필드가 있는지 확인합니다. */
  private String requiredString(JsonNode node, String field) {
    var value = node.path(field).asString(null);
    if (value == null || value.isBlank()) {
      throw new BusinessException(ErrorCode.GMAIL_SEARCH_FAILED);
    }
    return value;
  }

  /** Gmail 호출 결과를 검증하고 API 오류를 공통 업무 예외로 변환합니다. */
  private JsonNode callGmail(Supplier<JsonNode> request) {
    try {
      var result = request.get();
      if (result == null || !result.isObject()) {
        throw new BusinessException(ErrorCode.GMAIL_SEARCH_FAILED);
      }
      return result;
    } catch (RestClientResponseException exception) {
      if (exception.getStatusCode().value() == 401) {
        throw new BusinessException(ErrorCode.GMAIL_REAUTH_REQUIRED);
      }
      throw new BusinessException(ErrorCode.GMAIL_SEARCH_FAILED);
    } catch (RestClientException exception) {
      throw new BusinessException(ErrorCode.GMAIL_SEARCH_FAILED);
    }
  }
}
