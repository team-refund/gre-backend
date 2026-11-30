package com.teamrefund.gre.ai.orchestrator;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import lombok.Data;

/** 지휘자가 정한 다음 행동과 판단 근거입니다. 실제 상태 변경과 발송 권한은 서비스에서 검증합니다. */
@Data
public class OrchestratorDecision {
  /** 지휘자가 선택한 다음 행동입니다. */
  private NextAction nextAction;

  /** 판단의 한국어 근거입니다. */
  private String reason;

  /** 판단이나 자료 작성의 근거로 사용한 증빙 DB ID 목록입니다. */
  private List<Long> supportingEvidenceIds;

  /** 사용자에게 추가로 요청할 질문 목록입니다. */
  private List<RequiredInformation> requiredInformation;

  /** 다음 행동이 이메일 작성일 때 사용할 작성 목적입니다. */
  private String draftPurpose;

  @JsonCreator
  public OrchestratorDecision(
      @JsonProperty("nextAction") NextAction nextAction,
      @JsonProperty("reason") String reason,
      @JsonProperty("supportingEvidenceIds") List<Long> supportingEvidenceIds,
      @JsonProperty("requiredInformation") List<RequiredInformation> requiredInformation,
      @JsonProperty("draftPurpose") String draftPurpose) {
    this.nextAction = nextAction;
    this.reason = reason;
    this.supportingEvidenceIds = supportingEvidenceIds;
    this.requiredInformation = requiredInformation;
    this.draftPurpose = draftPurpose;
  }
}
