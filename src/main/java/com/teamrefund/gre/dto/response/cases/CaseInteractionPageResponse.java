package com.teamrefund.gre.dto.response.cases;

import java.util.List;
import lombok.Value;

@Value
public class CaseInteractionPageResponse {
  List<CaseInteractionResponse> items;
  int page;
  int size;
  long total;
}
