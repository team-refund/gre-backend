package com.teamrefund.gre.entity.policy;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.teamrefund.gre.dto.response.policy.PolicyRagResponse.Clause;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@JsonIgnoreProperties({"searchStatus", "searchNote"})
public class PolicyReviewResult {
  private List<Clause> clauses;
  private List<ClauseReview> reviews;
  private String evidenceGaps;

  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  @JsonIgnoreProperties({"applicability", "reason"})
  public static class ClauseReview {
    private String chunkId;
    private String missingInformation;
  }
}
