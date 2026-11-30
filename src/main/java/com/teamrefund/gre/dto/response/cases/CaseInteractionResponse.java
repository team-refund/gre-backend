package com.teamrefund.gre.dto.response.cases;

import java.time.Instant;
import lombok.Value;
import tools.jackson.databind.JsonNode;

@Value
public class CaseInteractionResponse {
  long interactionId;
  long caseId;
  long originRunId;
  String interactionType;
  String status;
  String prompt;
  JsonNode options;
  JsonNode response;
  Instant createdAt;
  Instant respondedAt;
}
