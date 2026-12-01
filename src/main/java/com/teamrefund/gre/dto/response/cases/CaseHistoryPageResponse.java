package com.teamrefund.gre.dto.response.cases;

import java.time.Instant;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Data;

@Data
@AllArgsConstructor
public class CaseHistoryPageResponse {
  private List<History> items;
  private int page;
  private int size;
  private long total;

  @Data
  @AllArgsConstructor
  public static class History {
    private Long id;
    private Long caseId;
    private String status;
    private String description;
    private Instant createdAt;
  }
}
