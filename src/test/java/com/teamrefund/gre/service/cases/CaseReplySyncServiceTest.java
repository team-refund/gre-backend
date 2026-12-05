package com.teamrefund.gre.service.cases;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import com.teamrefund.gre.dao.cases.CaseDao;
import com.teamrefund.gre.dao.gmail.GmailMessageDao;
import com.teamrefund.gre.dto.query.gmail.CaseEmailMessageResult;
import com.teamrefund.gre.dto.query.gmail.GmailMessageSearchResult;
import com.teamrefund.gre.dto.query.gmail.GmailMessageSummary;
import com.teamrefund.gre.entity.cases.Case;
import com.teamrefund.gre.entity.orchestrator.OrchestratorRun;
import com.teamrefund.gre.service.auth.ActiveUserService;
import com.teamrefund.gre.service.gmail.GmailMessageService;
import com.teamrefund.gre.service.gmail.GmailThreadService;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class CaseReplySyncServiceTest {
  private final ActiveUserService users = mock(ActiveUserService.class);
  private final CaseDao cases = mock(CaseDao.class);
  private final GmailMessageDao messages = mock(GmailMessageDao.class);
  private final GmailThreadService gmail = mock(GmailThreadService.class);
  private final CaseLifecycleService lifecycle = mock(CaseLifecycleService.class);
  private final GmailMessageService gmailMessages = mock(GmailMessageService.class);
  private final Instant sentAt = Instant.parse("2026-12-02T01:00:00Z");
  private final CaseReplySyncService service =
      new CaseReplySyncService(users, cases, messages, gmail, lifecycle, gmailMessages);

  @BeforeEach
  void prepare() {
    var item = new Case();
    item.setCasesStatus("IN_PROGRESS");
    item.setMerchantEmail("seller@example.test");
    item.setOrderNumber("ORDER-1");
    when(users.requireActiveUserId("buyer")).thenReturn(2L);
    when(cases.findByIdAndUserId(33, 2)).thenReturn(item);
    var outbound = new CaseEmailMessageResult();
    outbound.setMessageId(8L);
    outbound.setGmailThreadId("thread");
    outbound.setSentOrReceivedAt(sentAt);
    when(messages.findLatestOutbound(33)).thenReturn(outbound);
  }

  @Test
  void importsThreadBeforeEnqueuingTheSavedReply() {
    var run = new OrchestratorRun();
    when(messages.findLatestUnqueuedReplyMessageId(33, 8)).thenReturn(9L);
    when(lifecycle.analyzeReply("buyer", 33, 9)).thenReturn(run);
    assertThat(service.check("buyer", 33)).isSameAs(run);

    var order = inOrder(gmail, messages, lifecycle);
    order.verify(gmail).save("buyer", 33, "seller@example.test", "thread");
    order.verify(messages).findLatestUnqueuedReplyMessageId(33, 8);
    order.verify(lifecycle).analyzeReply("buyer", 33, 9);
  }

  @Test
  void searchesAnotherThreadWhenTheOriginalThreadHasNoReply() {
    var run = new OrchestratorRun();
    when(messages.findLatestUnqueuedReplyMessageId(33, 8)).thenReturn(null, 10L);
    when(lifecycle.analyzeReply("buyer", 33, 10)).thenReturn(run);

    assertThat(service.check("buyer", 33)).isSameAs(run);
    var order = inOrder(gmail, lifecycle);
    order.verify(gmail).save("buyer", 33, "seller@example.test", "thread");
    order
        .verify(gmail)
        .saveReplyFromAnotherThread(
            "buyer", 33, "seller@example.test", "ORDER-1", "thread", sentAt);
    order.verify(lifecycle).analyzeReply("buyer", 33, 10);
  }

  @Test
  void listsOnlyRepliesThatCanPassTheOutboundTimeCheck() {
    var earlier =
        new GmailMessageSummary("old", "thread", null, null, null, sentAt.minusSeconds(1));
    var sameTime = new GmailMessageSummary("same", "thread", null, null, null, sentAt);
    var later = new GmailMessageSummary("new", "thread", null, null, null, sentAt.plusSeconds(1));
    var noTime = new GmailMessageSummary("unknown", "thread", null, null, null, null);
    when(gmailMessages.searchReplyMetadata("buyer", "seller@example.test", null))
        .thenReturn(
            new GmailMessageSearchResult(List.of(earlier, sameTime, later, noTime), "next"));

    var result = service.listCandidates("buyer", 33, null);

    assertThat(result.getMessages()).containsExactly(later);
    assertThat(result.getNextPageToken()).isEqualTo("next");
  }

  @Test
  void importsAndAnalyzesTheSellerReplyFromAUserSelectedThread() {
    var run = new OrchestratorRun();
    when(messages.findSellerMessageId(
            33, "selected", "seller@example.test", sentAt, "gmail-message"))
        .thenReturn(10L);
    when(lifecycle.analyzeSelectedReply("buyer", 33, 10)).thenReturn(run);

    assertThat(service.analyzeSelectedThread("buyer", 33, "selected", "gmail-message"))
        .isSameAs(run);

    var order = inOrder(gmail, messages, lifecycle);
    order
        .verify(gmail)
        .saveSelectedReply("buyer", 33, "seller@example.test", "selected", "gmail-message", sentAt);
    order
        .verify(messages)
        .findSellerMessageId(33, "selected", "seller@example.test", sentAt, "gmail-message");
    order.verify(lifecycle).analyzeSelectedReply("buyer", 33, 10);
  }

  @Test
  void doesNotEnqueueWhenThreadHasNoReply() {
    when(messages.findLatestUnqueuedReplyMessageId(33, 8)).thenReturn(null);
    assertThat(service.check("buyer", 33)).isNull();
    verifyNoInteractions(lifecycle);
  }
}
