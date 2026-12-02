package com.teamrefund.gre.dto.query.cases;

import com.teamrefund.gre.dto.query.email.EmailDraftSummary;
import com.teamrefund.gre.entity.cases.Case;
import com.teamrefund.gre.entity.cases.CaseEvidence;
import com.teamrefund.gre.entity.orchestrator.OrchestratorRun;
import java.util.List;
import lombok.Value;

/** 서비스에서 구성한 상세 조회 결과입니다. Controller가 화면에 필요한 필드만 DTO로 변환합니다. */
@Value
public class CaseDetailResult {
  /** 소유권 확인을 마친 사건의 DB 정보입니다. */
  Case refundCase;

  /** 최신 수정 요구사항이며, 수정 이력이 없으면 등록 당시 입력입니다. */
  String requirement;

  /** 가장 최근에 등록된 Run입니다. 실행 이력이 없으면 null입니다. */
  OrchestratorRun latestRun;

  /** 사건에 연결된 이메일 초안의 목록 요약입니다. */
  List<EmailDraftSummary> emailDrafts;

  /** 사건에 첨부된 증빙 메타데이터입니다. 파일 원문은 포함하지 않습니다. */
  List<CaseEvidence> evidences;
}
