package com.teamrefund.gre.dto.query.community;

import com.teamrefund.gre.entity.cases.CaseStatusHistory;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Data;

/** 글쓰기 AI가 참고할 사건 요약, 현재 상태, 진행 이력입니다. */
@Data
@AllArgsConstructor
public class PostDraftSourceResult {
  private Long caseId;
  private String caseStatus;
  private String caseSummary;
  private List<CaseStatusHistory> histories;
}
