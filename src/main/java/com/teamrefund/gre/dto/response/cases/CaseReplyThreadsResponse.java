package com.teamrefund.gre.dto.response.cases;

import java.time.Instant;
import java.util.List;

public record CaseReplyThreadsResponse(List<Message> messages, String nextPageToken) {
  public record Message(
      String messageId, String threadId, String from, String subject, Instant receivedAt) {}
}
