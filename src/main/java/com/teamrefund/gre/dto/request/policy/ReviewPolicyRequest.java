package com.teamrefund.gre.dto.request.policy;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class ReviewPolicyRequest {
  @NotBlank private String caseAnalysis;
}
