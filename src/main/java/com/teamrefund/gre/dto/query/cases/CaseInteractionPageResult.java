package com.teamrefund.gre.dto.query.cases;

import com.teamrefund.gre.entity.cases.CaseInteraction;
import java.util.List;
import lombok.Value;

@Value
public class CaseInteractionPageResult {
  List<CaseInteraction> items;
  long total;
}
