package com.teamrefund.gre.dto.response.policy;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.teamrefund.gre.dto.response.policy.PolicyRagResponse.Clause;
import com.teamrefund.gre.dto.response.policy.PolicyRagResponse.Review;
import com.teamrefund.gre.dto.response.policy.PolicyRagResponse.SearchStatus;
import java.util.List;
import lombok.Getter;

@Getter
public class PolicyRagTestResponse {
  @JsonInclude(JsonInclude.Include.NON_NULL)
  private final Long policyRagResultId;

  private final SearchStatus searchStatus;
  private final String searchNote;
  private final List<Clause> clauses;
  private final List<Review> reviews;
  private final String evidenceGaps;
  private final List<Double> similarityScores;

  public PolicyRagTestResponse(Long policyRagResultId, PolicyRagResponse review) {
    this.policyRagResultId = policyRagResultId;
    this.searchStatus = review.getSearchStatus();
    this.searchNote = review.getSearchNote();
    this.clauses = review.getClauses();
    this.reviews = review.getReviews();
    this.evidenceGaps = review.getEvidenceGaps();
    this.similarityScores = review.getSimilarityScores();
  }
}
