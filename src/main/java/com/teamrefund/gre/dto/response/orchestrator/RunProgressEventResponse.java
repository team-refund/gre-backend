package com.teamrefund.gre.dto.response.orchestrator;

import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public class RunProgressEventResponse {
  private final String stage;
  private final String message;
}
