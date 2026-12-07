package com.teamrefund.gre.tool.email;

import com.teamrefund.gre.ai.policy.PolicyApplicability;
import java.time.LocalDate;
import java.util.List;

/** 이메일 생성 모델의 입력과 응답 데이터 구조입니다. */
public final class EmailDraftModels {
  private EmailDraftModels() {}

  public record DraftContent(
      String subject, String body, String summary, List<String> missingInformation) {}

  public record CaseInput(
      String merchantName,
      String orderNumber,
      LocalDate purchasedAt,
      Long paymentAmountKrw,
      String requestedResolution) {}

  public record AnalysisInput(String summary, List<FactInput> facts, List<String> uncertainties) {}

  public record FactInput(String field, String value, String sourceType, boolean verified) {}

  public record PolicyInput(
      String policyName,
      String originalTextEn,
      PolicyApplicability applicability,
      String reason,
      String missingInformation) {}
}
