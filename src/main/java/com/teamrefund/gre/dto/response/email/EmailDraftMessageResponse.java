package com.teamrefund.gre.dto.response.email;

import com.teamrefund.gre.entity.email.EmailDraftMessage;
import java.time.Instant;
import lombok.Value;

@Value
public class EmailDraftMessageResponse {
  long id;
  String role;
  String content;
  Instant createdAt;

  public EmailDraftMessageResponse(EmailDraftMessage message) {
    id = message.getId();
    role = message.getRole();
    content = message.getContent();
    createdAt = message.getCreatedAt();
  }
}
