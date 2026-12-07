package com.teamrefund.gre.dto.response.cases;

import lombok.Value;

@Value
public class CaseTotalsResponse {
  long totalCount;
  long finishedCount;
}
