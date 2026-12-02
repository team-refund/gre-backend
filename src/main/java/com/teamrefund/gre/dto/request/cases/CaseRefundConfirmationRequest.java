package com.teamrefund.gre.dto.request.cases;

import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class CaseRefundConfirmationRequest {
  @NotNull private Boolean refunded;
}
