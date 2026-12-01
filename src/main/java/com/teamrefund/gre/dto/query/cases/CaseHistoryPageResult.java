package com.teamrefund.gre.dto.query.cases;

import com.teamrefund.gre.entity.cases.CaseStatusHistory;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Data;

@Data
@AllArgsConstructor
public class CaseHistoryPageResult {
  private List<CaseStatusHistory> items;
  private long total;
}
