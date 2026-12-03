package com.teamrefund.gre.dto.query.community;

import lombok.AllArgsConstructor;
import lombok.Data;

/** 글쓰기 AI가 참고할 사건 요약과 현재 상태입니다. */
@Data
@AllArgsConstructor
public class PostDraftSourceResult {
  private Long caseId;
  private String caseStatus;
  private String caseSummary;
}
