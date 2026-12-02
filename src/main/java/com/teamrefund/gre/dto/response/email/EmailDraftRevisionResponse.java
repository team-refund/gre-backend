package com.teamrefund.gre.dto.response.email;

import java.util.List;
import lombok.Value;

@Value
public class EmailDraftRevisionResponse {
  long assistantMessageId;
  String subject;
  String body;
  String summary;
  List<String> missingInformation;
  boolean clarificationRequired;
}
