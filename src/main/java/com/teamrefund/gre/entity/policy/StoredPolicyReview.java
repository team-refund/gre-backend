package com.teamrefund.gre.entity.policy;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.teamrefund.gre.dto.response.policy.PolicyRagResponse.Applicability;
import com.teamrefund.gre.dto.response.policy.PolicyRagResponse.Clause;
import com.teamrefund.gre.dto.response.policy.PolicyRagResponse.SearchStatus;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
public class StoredPolicyReview {
  private Long caseId;
  private Long policyRagResultId;

  @JsonFormat(with = JsonFormat.Feature.READ_UNKNOWN_ENUM_VALUES_AS_NULL)
  private SearchStatus searchStatus;

  private String searchNote;
  private List<Double> similarityScores;
  private List<Clause> clauses;
  private List<ClauseReview> reviews;
  private String evidenceGaps;

  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class ClauseReview {
    private String chunkId;

    @JsonFormat(with = JsonFormat.Feature.READ_UNKNOWN_ENUM_VALUES_AS_NULL)
    private Applicability applicability;

    private String reason;
    private String missingInformation;
  }
}
