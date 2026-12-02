package com.teamrefund.gre.ai.orchestrator;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.LocalDate;
import java.util.List;
import lombok.Data;

/** Run을 시작할 때 DB에서 조회한 사건 정보와 사실·증빙·이메일 참조를 담습니다. */
@Data
public class CaseContext {
  /** DB 사건 ID입니다. */
  private Long caseId;

  /** 사건의 현재 업무 상태 코드입니다. */
  private String caseStatus;

  /** 사건 유형 코드입니다. */
  private String caseType;

  /** 판매자 또는 쇼핑몰 이름입니다. */
  private String merchantName;

  /** 상품을 구매한 사이트 주소입니다. */
  private String purchaseSite;

  /** 판매자가 부여한 주문번호입니다. */
  private String orderNumber;

  /** 상품 구매일입니다. */
  private LocalDate purchasedAt;

  /** 원화 기준 정수 결제 금액입니다. 확인되지 않으면 null입니다. */
  private Long paymentAmountKrw;

  /** 사용자가 원하는 해결 내용입니다. */
  private String requestedResolution;

  /** 출처와 확인 여부를 함께 기록한 사실 목록입니다. 모든 항목이 검증 완료인 것은 아닙니다. */
  private List<VerifiedFact> verifiedFacts;

  /** 사건에 연결된 증빙의 DB ID 목록입니다. */
  private List<Long> evidenceIds;

  /** 사건과 관련된 이메일의 DB ID 목록입니다. */
  private List<Long> relatedMessageIds;

  @JsonCreator
  public CaseContext(
      @JsonProperty("caseId") Long caseId,
      @JsonProperty("caseStatus") String caseStatus,
      @JsonProperty("caseType") String caseType,
      @JsonProperty("merchantName") String merchantName,
      @JsonProperty("purchaseSite") String purchaseSite,
      @JsonProperty("orderNumber") String orderNumber,
      @JsonProperty("purchasedAt") LocalDate purchasedAt,
      @JsonProperty("paymentAmountKrw") Long paymentAmountKrw,
      @JsonProperty("requestedResolution") String requestedResolution,
      @JsonProperty("verifiedFacts") List<VerifiedFact> verifiedFacts,
      @JsonProperty("evidenceIds") List<Long> evidenceIds,
      @JsonProperty("relatedMessageIds") List<Long> relatedMessageIds) {
    this.caseId = caseId;
    this.caseStatus = caseStatus;
    this.caseType = caseType;
    this.merchantName = merchantName;
    this.purchaseSite = purchaseSite;
    this.orderNumber = orderNumber;
    this.purchasedAt = purchasedAt;
    this.paymentAmountKrw = paymentAmountKrw;
    this.requestedResolution = requestedResolution;
    this.verifiedFacts = verifiedFacts;
    this.evidenceIds = evidenceIds;
    this.relatedMessageIds = relatedMessageIds;
  }

  /** 출처와 확인 여부를 함께 기록한 개별 사실입니다. */
  @Data
  public static class VerifiedFact {
    /** 사실이 설명하는 항목 이름입니다. */
    private String field;

    /** 해당 항목의 값입니다. */
    private String value;

    /** 사실의 출처 종류입니다. 예: CASE, EVIDENCE, EMAIL, CASE_INTERACTION. */
    private String sourceType;

    /** 출처를 추적하기 위한 식별자입니다. */
    private String sourceId;

    /** 출처를 통해 사실 확인이 완료되었는지 나타냅니다. */
    private boolean verified;

    @JsonCreator
    public VerifiedFact(
        @JsonProperty("field") String field,
        @JsonProperty("value") String value,
        @JsonProperty("sourceType") String sourceType,
        @JsonProperty("sourceId") String sourceId,
        @JsonProperty("verified") boolean verified) {
      this.field = field;
      this.value = value;
      this.sourceType = sourceType;
      this.sourceId = sourceId;
      this.verified = verified;
    }
  }
}
