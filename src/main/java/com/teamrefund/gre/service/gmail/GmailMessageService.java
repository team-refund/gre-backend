package com.teamrefund.gre.service.gmail;

import com.teamrefund.gre.dto.query.gmail.GmailMessageSearchResult;
import com.teamrefund.gre.dto.query.gmail.GmailMessageSummary;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.exception.ErrorCode;
import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.util.UriBuilder;
import tools.jackson.databind.JsonNode;

@Service
public class GmailMessageService {
  private static final String MESSAGES_PATH = "/gmail/v1/users/me/messages";
  private static final int PAGE_SIZE = 10;
  private static final Pattern SEARCHABLE_SENDER =
      Pattern.compile("[a-zA-Z0-9._+%'-]+@[a-zA-Z0-9.-]+");

  private final GmailAccessTokenService accessTokenService;
  private final RestClient gmailClient;

  public GmailMessageService(
      GmailAccessTokenService accessTokenService,
      @Qualifier("gmailApiClient") RestClient gmailClient) {
    this.accessTokenService = accessTokenService;
    this.gmailClient = gmailClient;
  }

  /** Gmail 검색 결과에서 현재 페이지의 메시지 요약과 다음 페이지 토큰을 반환합니다. */
  public GmailMessageSearchResult search(String loginId, String query, String pageToken) {
    return search(loginId, query, pageToken, true);
  }

  public GmailMessageSearchResult searchReplyMetadata(
      String loginId, String sender, String pageToken) {
    if (sender == null
        || !SEARCHABLE_SENDER.matcher(sender.strip()).matches()
        || (pageToken != null && pageToken.length() > 2048)) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
    return search(loginId, "from:" + sender.strip() + " -in:drafts", pageToken, false);
  }

  private GmailMessageSearchResult search(
      String loginId, String query, String pageToken, boolean includeSnippet) {
    var token = accessTokenService.getReadToken(loginId);
    try {
      var page = fetchMessagePage(token, query, pageToken);
      var messages = new ArrayList<GmailMessageSummary>();
      for (var item : page.path("messages")) {
        messages.add(fetchMessageSummary(token, item.path("id").asString(), includeSnippet));
      }
      return new GmailMessageSearchResult(
          List.copyOf(messages), page.path("nextPageToken").asString(null));
    } catch (RestClientResponseException exception) {
      if (exception.getStatusCode().value() == 401) {
        throw new BusinessException(ErrorCode.GMAIL_REAUTH_REQUIRED);
      }
      throw new BusinessException(ErrorCode.GMAIL_SEARCH_FAILED);
    } catch (RestClientException exception) {
      throw new BusinessException(ErrorCode.GMAIL_SEARCH_FAILED);
    }
  }

  /** Gmail에서 메시지 ID 목록과 페이지 정보를 조회합니다. */
  private JsonNode fetchMessagePage(String accessToken, String query, String pageToken) {
    var page =
        gmailClient
            .get()
            .uri(builder -> buildMessageListUri(builder, query, pageToken))
            .headers(headers -> headers.setBearerAuth(accessToken))
            .retrieve()
            .body(JsonNode.class);
    if (page == null || !page.isObject()) {
      throw new BusinessException(ErrorCode.GMAIL_SEARCH_FAILED);
    }
    return page;
  }

  /** 검색어와 페이지 토큰을 Gmail 메시지 목록 요청 URI에 넣습니다. */
  private URI buildMessageListUri(UriBuilder builder, String query, String pageToken) {
    builder.path(MESSAGES_PATH).queryParam("maxResults", PAGE_SIZE);
    var parameters = new HashMap<String, String>();
    if (query != null && !query.isBlank()) {
      builder.queryParam("q", "{query}");
      parameters.put("query", query);
    }
    if (pageToken != null && !pageToken.isBlank()) {
      builder.queryParam("pageToken", "{pageToken}");
      parameters.put("pageToken", pageToken);
    }
    return builder.build(parameters);
  }

  /** 메시지 ID로 발신자, 제목, 날짜 등 목록에 필요한 정보를 조회합니다. */
  private GmailMessageSummary fetchMessageSummary(
      String accessToken, String messageId, boolean includeSnippet) {
    var message =
        gmailClient
            .get()
            .uri(
                builder ->
                    builder
                        .path(MESSAGES_PATH + "/{id}")
                        .queryParam("format", "metadata")
                        .queryParam("metadataHeaders", "From", "Subject")
                        .queryParam(
                            "fields",
                            includeSnippet
                                ? "id,threadId,snippet,internalDate,payload(headers)"
                                : "id,threadId,internalDate,payload(headers)")
                        .build(messageId))
            .headers(headers -> headers.setBearerAuth(accessToken))
            .retrieve()
            .body(JsonNode.class);
    if (message == null || !message.isObject()) {
      throw new BusinessException(ErrorCode.GMAIL_SEARCH_FAILED);
    }
    var headers = message.path("payload").path("headers");
    return new GmailMessageSummary(
        message.path("id").asString(),
        message.path("threadId").asString(),
        findHeader(headers, "From"),
        findHeader(headers, "Subject"),
        includeSnippet ? message.path("snippet").asString(null) : null,
        Instant.ofEpochMilli(message.path("internalDate").asLong()));
  }

  /** Gmail 메타데이터에서 이름이 일치하는 헤더 값을 찾습니다. */
  private String findHeader(JsonNode headers, String name) {
    for (var header : headers) {
      if (name.equalsIgnoreCase(header.path("name").asString())) {
        return header.path("value").asString(null);
      }
    }
    return null;
  }
}
