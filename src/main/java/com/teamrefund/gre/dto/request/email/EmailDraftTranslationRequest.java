package com.teamrefund.gre.dto.request.email;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;

@Getter
public class EmailDraftTranslationRequest {
  @NotBlank
  @Size(max = 255)
  private final String subject;

  @NotBlank
  @Size(max = 20000)
  private final String body;

  @JsonCreator
  public EmailDraftTranslationRequest(
      @JsonProperty("subject") String subject, @JsonProperty("body") String body) {
    this.subject = subject;
    this.body = body;
  }
}
