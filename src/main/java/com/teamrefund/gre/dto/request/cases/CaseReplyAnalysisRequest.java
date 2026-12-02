package com.teamrefund.gre.dto.request.cases;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class CaseReplyAnalysisRequest {
  @NotNull @Positive private Long messageId;
}
