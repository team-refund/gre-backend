package com.teamrefund.gre.dto.query.gmail;

import java.time.Instant;

/** 사건에 저장된 답장 대상 Gmail 메시지입니다. */
public record GmailReplyTarget(
    String threadId, String messageId, String subject, String sender, Instant occurredAt) {
  public GmailReplyTarget(String threadId, String messageId) {
    this(threadId, messageId, null, null, null);
  }
}
