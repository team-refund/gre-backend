package com.teamrefund.gre.dto.response.email;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Getter;

@Getter
public class EmailDraftTranslationResponse {
  private final String subject;
  private final String body;

  @JsonCreator
  public EmailDraftTranslationResponse(
      @JsonProperty("subject") String subject, @JsonProperty("body") String body) {
    this.subject = subject;
    this.body = body;
  }
}
