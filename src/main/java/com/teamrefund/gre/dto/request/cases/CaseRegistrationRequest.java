package com.teamrefund.gre.dto.request.cases;

import com.fasterxml.jackson.annotation.JsonSetter;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import lombok.Data;
import tools.jackson.databind.JsonNode;

@Data
public class CaseRegistrationRequest {
  @NotNull private CaseType caseType;

  @NotBlank
  @Size(max = 255)
  private String merchantName;

  @NotBlank
  @Email
  @Size(max = 255)
  private String merchantEmail;

  @NotBlank
  @Size(max = 500)
  private String purchaseSite;

  @NotBlank
  @Size(max = 100)
  private String orderNumber;

  @NotNull private LocalDate purchaseDate;

  @NotNull
  @Positive
  @Max(9_999_999_999_999L)
  private Long paymentAmount;

  @NotBlank
  @Size(max = 10000)
  private String requirement;

  @JsonSetter("paymentAmount")
  public void setPaymentAmount(JsonNode value) {
    if (value == null || value.isNull()) {
      paymentAmount = null;
      return;
    }
    if (value.isIntegralNumber() && value.canConvertToLong()) {
      paymentAmount = value.longValue();
      return;
    }
    if (value.isString()) {
      paymentAmount = Long.valueOf(value.asString());
      return;
    }
    throw new IllegalArgumentException("paymentAmount must be a whole number in KRW");
  }

  public enum CaseType {
    REFUND_DELAY,
    PAYMENT_ERROR,
    DELIVERY_ISSUE,
    PRODUCT_DAMAGED,
    WRONG_PRODUCT,
    REFUND_REFUSED,
    OTHER
  }
}
