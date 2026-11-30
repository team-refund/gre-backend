package com.teamrefund.gre.ai.relief;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.teamrefund.gre.ai.orchestrator.AgentResultStatus;
import java.util.List;
import lombok.Data;

/** 작성한 피해구제 자료 내용입니다. 실제 파일 생성과 저장은 별도 서비스에서 처리합니다. */
@Data
public class ReliefDocumentResult {
  /** DB 사건 ID입니다. */
  private Long caseId;

  /** 실행 상태입니다. 사건의 업무 상태와 구분합니다. */
  private AgentResultStatus status;

  /** 작성한 피해구제 자료의 제목입니다. */
  private String title;

  /** 작성한 피해구제 자료의 본문입니다. */
  private String content;

  /** 판단이나 자료 작성의 근거로 사용한 증빙 DB ID 목록입니다. */
  private List<Long> supportingEvidenceIds;

  /** 사건과 관련된 이메일의 DB ID 목록입니다. */
  private List<Long> relatedMessageIds;

  /** 판단에 필요한 추가 사실·증빙입니다. 사용자 질문 생성 여부는 지휘자가 결정합니다. */
  private List<String> missingInformation;

  /** 사용자에게 설명할 수 있는 한국어 결과 요약입니다. */
  private String summary;

  /** 외부에 공개 가능한 오류 코드입니다. 예외 원문이나 인증 정보는 담지 않습니다. */
  private String safeErrorCode;

  @JsonCreator
  public ReliefDocumentResult(
      @JsonProperty("caseId") Long caseId,
      @JsonProperty("status") AgentResultStatus status,
      @JsonProperty("title") String title,
      @JsonProperty("content") String content,
      @JsonProperty("supportingEvidenceIds") List<Long> supportingEvidenceIds,
      @JsonProperty("relatedMessageIds") List<Long> relatedMessageIds,
      @JsonProperty("missingInformation") List<String> missingInformation,
      @JsonProperty("summary") String summary,
      @JsonProperty("safeErrorCode") String safeErrorCode) {
    this.caseId = caseId;
    this.status = status;
    this.title = title;
    this.content = content;
    this.supportingEvidenceIds = supportingEvidenceIds;
    this.relatedMessageIds = relatedMessageIds;
    this.missingInformation = missingInformation;
    this.summary = summary;
    this.safeErrorCode = safeErrorCode;
  }
}
