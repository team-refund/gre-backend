package com.teamrefund.gre.dto.request.email;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class EmailDraftRevisionRequest {
  @NotBlank
  @Size(max = 255)
  private String currentSubject;

  @NotBlank
  @Size(max = 20000)
  private String currentBody;

  @NotBlank
  @Size(max = 2000)
  private String instructions;

  @NotBlank
  @Size(max = 35)
  private String language;
}
