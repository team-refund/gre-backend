package com.teamrefund.gre.dto.response.email;

import java.time.Instant;
import java.util.List;

public record EmailReplyThreadResponse(
    String threadId, String subject, String sender, Instant occurredAt) {
  public record Page(List<EmailReplyThreadResponse> items, int page, boolean hasNext) {}
}
