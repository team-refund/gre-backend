package com.teamrefund.gre.dto.request.cases;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class CaseReplyThreadRequest {
  @NotBlank
  @Pattern(regexp = "[a-zA-Z0-9_-]{1,255}")
  private String threadId;

  @NotBlank
  @Pattern(regexp = "[a-zA-Z0-9_-]{1,255}")
  private String messageId;
}
