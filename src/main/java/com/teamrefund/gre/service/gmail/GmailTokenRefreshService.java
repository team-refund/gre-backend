package com.teamrefund.gre.service.gmail;

import com.teamrefund.gre.entity.gmail.GmailAuthorizedClient;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.exception.ErrorCode;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.config.oauth2.client.CommonOAuth2Provider;
import org.springframework.security.oauth2.client.endpoint.OAuth2RefreshTokenGrantRequest;
import org.springframework.security.oauth2.client.endpoint.RestClientRefreshTokenTokenResponseClient;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.OAuth2RefreshToken;
import org.springframework.security.oauth2.core.endpoint.OAuth2AccessTokenResponse;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClientException;

@Service
public class GmailTokenRefreshService {
  private final RestClientRefreshTokenTokenResponseClient refreshClient;
  private final GmailTokenCipher tokenCipher;
  private final GmailTokenStorageService tokenStorageService;
  private final String clientId;
  private final String clientSecret;

  public GmailTokenRefreshService(
      RestClientRefreshTokenTokenResponseClient refreshClient,
      GmailTokenCipher tokenCipher,
      GmailTokenStorageService tokenStorageService,
      @Value("${gre.gmail.oauth.client-id}") String clientId,
      @Value("${gre.gmail.oauth.client-secret}") String clientSecret) {
    this.refreshClient = refreshClient;
    this.tokenCipher = tokenCipher;
    this.tokenStorageService = tokenStorageService;
    this.clientId = clientId;
    this.clientSecret = clientSecret;
  }

  /** Google에 액세스 토큰 갱신을 요청하고 새 토큰을 저장합니다. */
  void refresh(long userId, String loginId, GmailAuthorizedClient client) {
    if (client.getRefreshTokenValue() == null) {
      throw requireReauthorization(userId, loginId, client);
    }
    if (clientId.isBlank() || clientSecret.isBlank()) {
      throw new BusinessException(ErrorCode.GMAIL_OAUTH_UNAVAILABLE);
    }
    var request = createRefreshRequest(client);
    var tokens = requestRefreshedTokens(userId, loginId, client, request);
    tokenStorageService.saveRefreshedToken(userId, loginId, client, tokens);
  }

  /** 암호화된 토큰을 복호화하고 Google에 보낼 갱신 요청을 구성합니다. */
  private OAuth2RefreshTokenGrantRequest createRefreshRequest(GmailAuthorizedClient client) {
    var principalName = client.getPrincipalName();
    var scopes = parseScopes(client.getAccessTokenScopes());
    var accessToken =
        new OAuth2AccessToken(
            OAuth2AccessToken.TokenType.BEARER,
            tokenCipher.decrypt(client.getAccessTokenValue(), principalName + ":access"),
            client.getAccessTokenIssuedAt(),
            client.getAccessTokenExpiresAt(),
            scopes);
    var refreshToken =
        new OAuth2RefreshToken(
            tokenCipher.decrypt(client.getRefreshTokenValue(), principalName + ":refresh"),
            client.getRefreshTokenIssuedAt());
    var registration =
        CommonOAuth2Provider.GOOGLE
            .getBuilder("gmail")
            .clientId(clientId)
            .clientSecret(clientSecret)
            .scope(scopes)
            .build();
    return new OAuth2RefreshTokenGrantRequest(registration, accessToken, refreshToken);
  }

  /** Google 토큰 갱신 응답을 가져오고 권한 만료와 통신 오류를 구분합니다. */
  private OAuth2AccessTokenResponse requestRefreshedTokens(
      long userId,
      String loginId,
      GmailAuthorizedClient client,
      OAuth2RefreshTokenGrantRequest request) {
    try {
      return refreshClient.getTokenResponse(request);
    } catch (OAuth2AuthorizationException exception) {
      if (OAuth2ErrorCodes.INVALID_GRANT.equals(exception.getError().getErrorCode())) {
        throw requireReauthorization(userId, loginId, client);
      }
      throw new BusinessException(ErrorCode.GMAIL_TOKEN_REFRESH_FAILED);
    } catch (RestClientException exception) {
      throw new BusinessException(ErrorCode.GMAIL_TOKEN_REFRESH_FAILED);
    }
  }

  /** Gmail 연결을 재인증 필요 상태로 바꾸고 호출자에게 전달할 예외를 만듭니다. */
  private BusinessException requireReauthorization(
      long userId, String loginId, GmailAuthorizedClient client) {
    tokenStorageService.markReauthRequired(userId, loginId, client);
    return new BusinessException(ErrorCode.GMAIL_REAUTH_REQUIRED);
  }

  /** 쉼표로 저장된 OAuth 권한 목록을 집합으로 변환합니다. */
  private Set<String> parseScopes(String scopes) {
    if (scopes == null || scopes.isBlank()) {
      return Set.of();
    }
    return Arrays.stream(scopes.split(",")).collect(Collectors.toUnmodifiableSet());
  }
}
