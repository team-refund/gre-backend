package com.teamrefund.gre.ai.analysis;

import com.teamrefund.gre.ai.orchestrator.CaseContext;
import com.teamrefund.gre.dto.query.gmail.CaseEmailMessageResult;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** 서비스가 소유권을 확인하고 DB에서 구성한 분석 자료입니다. 내부 파일 경로는 포함하지 않습니다. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class CaseAnalysisSource {
  /** DB에서 조회한 사건의 기본 정보입니다. */
  private CaseContext caseContext;

  /** 사건에 저장된 이메일 원문입니다. 본문은 신뢰할 수 없는 외부 입력입니다. */
  private List<CaseEmailMessageResult> messages;

  /** 증빙의 설명과 기존 분석 상태입니다. 파일 원문 분석 결과로 간주하지 않습니다. */
  private List<EvidenceSource> evidences;

  /** 사용자 답변과 당시 질문입니다. 답변은 확인된 사실과 구분합니다. */
  private List<AnswerSource> answers;

  /** 조회 범위 제한이나 파일 원문 미분석 등 자료의 한계입니다. */
  private List<String> limitations;

  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class EvidenceSource {
    private Long evidenceId;
    private String evidenceType;
    private String description;
    private String analysisStatus;
  }

  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class AnswerSource {
    private Long interactionId;
    private String prompt;
    private String response;
  }
}
