package com.teamrefund.gre.ai.email;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.teamrefund.gre.ai.orchestrator.AgentResultStatus;
import java.util.List;
import lombok.Data;

/** 생성한 이메일 초안 내용입니다. 저장·사용자 승인·발송 완료를 의미하지 않습니다. */
@Data
public class EmailDraftResult {
  /** DB 사건 ID입니다. */
  private Long caseId;

  /** 실행 상태입니다. 사건의 업무 상태와 구분합니다. */
  private AgentResultStatus status;

  /** 이메일 작성 목적 코드입니다. */
  private String purpose;

  /** 초안을 보낼 대상의 이메일 주소입니다. 실제 발송 전 서비스 검증이 필요합니다. */
  private String recipientEmail;

  /** 생성한 이메일 제목입니다. */
  private String subject;

  /** 생성한 이메일 본문입니다. */
  private String body;

  /** 첨부할 증빙의 DB ID 목록입니다. */
  private List<Long> attachmentEvidenceIds;

  /** 사용자에게 설명할 수 있는 한국어 결과 요약입니다. */
  private String summary;

  /** 사용자가 수정할 부분을 다시 설명해야 하는지 나타냅니다. */
  private boolean clarificationRequired;

  /** 판단에 필요한 추가 사실·증빙입니다. 사용자 질문 생성 여부는 지휘자가 결정합니다. */
  private List<String> missingInformation;

  /** 외부에 공개 가능한 오류 코드입니다. 예외 원문이나 인증 정보는 담지 않습니다. */
  private String safeErrorCode;

  @JsonCreator
  public EmailDraftResult(
      @JsonProperty("caseId") Long caseId,
      @JsonProperty("status") AgentResultStatus status,
      @JsonProperty("purpose") String purpose,
      @JsonProperty("recipientEmail") String recipientEmail,
      @JsonProperty("subject") String subject,
      @JsonProperty("body") String body,
      @JsonProperty("attachmentEvidenceIds") List<Long> attachmentEvidenceIds,
      @JsonProperty("summary") String summary,
      @JsonProperty("missingInformation") List<String> missingInformation,
      @JsonProperty("safeErrorCode") String safeErrorCode) {
    this.caseId = caseId;
    this.status = status;
    this.purpose = purpose;
    this.recipientEmail = recipientEmail;
    this.subject = subject;
    this.body = body;
    this.attachmentEvidenceIds = attachmentEvidenceIds;
    this.summary = summary;
    this.missingInformation = missingInformation;
    this.safeErrorCode = safeErrorCode;
  }
}
