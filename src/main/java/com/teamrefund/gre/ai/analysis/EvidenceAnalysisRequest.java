package com.teamrefund.gre.ai.analysis;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.teamrefund.gre.ai.orchestrator.AgentExecutionContext;
import com.teamrefund.gre.ai.orchestrator.CaseContext;
import java.util.List;
import lombok.Data;

/** 해당 사건에 속한 증빙의 분석을 요청합니다. 파일 접근 권한은 서비스에서 검증합니다. */
@Data
public class EvidenceAnalysisRequest {
  /** 현재 작업이 속한 Run·사건·단계의 식별 정보입니다. */
  private AgentExecutionContext executionContext;

  /** 사건의 기본 정보와 사실·증빙·메일 참조입니다. */
  private CaseContext caseContext;

  /** 사건에 연결된 증빙의 DB ID 목록입니다. */
  private List<Long> evidenceIds;

  @JsonCreator
  public EvidenceAnalysisRequest(
      @JsonProperty("executionContext") AgentExecutionContext executionContext,
      @JsonProperty("caseContext") CaseContext caseContext,
      @JsonProperty("evidenceIds") List<Long> evidenceIds) {
    this.executionContext = executionContext;
    this.caseContext = caseContext;
    this.evidenceIds = evidenceIds;
  }
}
