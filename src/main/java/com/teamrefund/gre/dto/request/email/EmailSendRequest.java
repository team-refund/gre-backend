package com.teamrefund.gre.dto.request.email;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class EmailSendRequest {
  @Size(max = 255)
  private String requestKey;

  @Positive private Integer retryAttemptCount;

  @Pattern(regexp = "[a-zA-Z0-9_-]{1,255}")
  private String replyThreadId;
}
