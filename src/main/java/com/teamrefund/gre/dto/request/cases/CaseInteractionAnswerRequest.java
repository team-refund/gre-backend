package com.teamrefund.gre.dto.request.cases;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.List;
import lombok.Data;
import tools.jackson.databind.JsonNode;

@Data
public class CaseInteractionAnswerRequest {
  @NotNull private JsonNode response;

  @Size(max = 100)
  private List<@NotNull @Positive Long> evidenceIds = List.of();
}
