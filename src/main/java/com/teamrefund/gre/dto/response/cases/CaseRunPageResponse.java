package com.teamrefund.gre.dto.response.cases;

import com.teamrefund.gre.dto.response.orchestrator.OrchestratorRunResponse;
import java.util.List;
import lombok.Value;

@Value
public class CaseRunPageResponse {
  List<OrchestratorRunResponse> items;
  int page;
  int size;
  long total;
}
