package com.teamrefund.gre.dto.response.cases;

import lombok.Value;

@Value
public class CaseStatusResponse {
  long caseId;
  String status;
}
