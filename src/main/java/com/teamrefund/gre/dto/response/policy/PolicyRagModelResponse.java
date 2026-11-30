package com.teamrefund.gre.dto.response.policy;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.teamrefund.gre.dto.response.policy.PolicyRagResponse.Review;
import com.teamrefund.gre.dto.response.policy.PolicyRagResponse.SearchStatus;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class PolicyRagModelResponse {
  @JsonFormat(with = JsonFormat.Feature.READ_UNKNOWN_ENUM_VALUES_AS_NULL)
  private SearchStatus searchStatus;

  private String searchNote;
  private List<Review> reviews;
  private String evidenceGaps;
}
