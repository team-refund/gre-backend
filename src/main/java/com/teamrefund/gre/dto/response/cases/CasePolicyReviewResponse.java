package com.teamrefund.gre.dto.response.cases;

import java.time.Instant;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Data;

@Data
@AllArgsConstructor
public class CasePolicyReviewResponse {
  private Long caseId;
  private Long runId;
  private String runStatus;
  private Instant completedAt;
  private Long policyRagResultId;
  private String searchStatus;
  private String searchNote;
  private String evidenceGaps;
  private List<PolicyEvidence> items;

  @Data
  @AllArgsConstructor
  public static class PolicyEvidence {
    private String chunkId;
    private String policyName;
    private String originalTextEn;
    private String officialUrl;
    private String applicability;
    private String reason;
    private String missingInformation;
  }
}
