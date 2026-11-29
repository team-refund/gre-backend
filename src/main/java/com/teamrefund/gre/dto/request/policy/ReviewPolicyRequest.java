package com.teamrefund.gre.dto.request.policy;

import jakarta.validation.constraints.NotBlank;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class ReviewPolicyRequest {
  @NotBlank private String caseAnalysis;
  @NotBlank private String platform;
}
