package com.teamrefund.gre.service.review;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.teamrefund.gre.ai.orchestrator.AgentExecutionContext;
import com.teamrefund.gre.ai.review.CaseReviewRequest;
import com.teamrefund.gre.dao.cases.CaseDao;
import com.teamrefund.gre.dao.cases.CaseEvidenceDao;
import com.teamrefund.gre.dao.cases.CaseInteractionDao;
import com.teamrefund.gre.dao.cases.CaseStatusHistoryDao;
import com.teamrefund.gre.dao.gmail.GmailMessageDao;
import com.teamrefund.gre.dao.orchestrator.OrchestratorRunDao;
import com.teamrefund.gre.dto.query.gmail.CaseEmailMessageResult;
import com.teamrefund.gre.entity.cases.Case;
import com.teamrefund.gre.entity.cases.CaseEvidence;
import com.teamrefund.gre.entity.orchestrator.OrchestratorRun;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.service.auth.ActiveUserService;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class CaseReviewSourceServiceTest {
  private final ActiveUserService users = mock(ActiveUserService.class);
  private final CaseDao cases = mock(CaseDao.class);
  private final OrchestratorRunDao runs = mock(OrchestratorRunDao.class);
  private final GmailMessageDao messages = mock(GmailMessageDao.class);
  private final CaseEvidenceDao evidences = mock(CaseEvidenceDao.class);
  private final CaseInteractionDao interactions = mock(CaseInteractionDao.class);
  private final CaseStatusHistoryDao histories = mock(CaseStatusHistoryDao.class);
  private final CaseReviewSourceService service =
      new CaseReviewSourceService(users, cases, runs, messages, evidences, interactions, histories);
  private final CaseReviewRequest request =
      new CaseReviewRequest(new AgentExecutionContext(11L, 7L, "analysis", null), null);

  @BeforeEach
  void prepare() {
    when(users.requireActiveUserId("test1")).thenReturn(2L);
    var run = new OrchestratorRun();
    run.setId(11L);
    run.setCaseId(7L);
    when(runs.findOwnedById(11, "test1")).thenReturn(run);
    var refundCase = new Case();
    refundCase.setId(7L);
    refundCase.setUserId(2L);
    refundCase.setMerchantName("DB merchant");
    refundCase.setPaymentAmount(129000L);
    when(cases.findByIdAndUserId(7, 2)).thenReturn(refundCase);
    when(messages.findPageByCaseId(7, 0, 101)).thenReturn(List.of());
    when(evidences.findByCaseIdAndUserId(7, 2)).thenReturn(List.of());
    when(interactions.findAnsweredByCaseId(7, 101)).thenReturn(List.of());
    when(histories.findRegistrationPrompt(7)).thenReturn("Original request");
  }

  @Test
  void reloadsCaseAndRequirementFromDatabase() {
    var result = service.load("test1", request);
    assertThat(result.getCaseContext().getMerchantName()).isEqualTo("DB merchant");
    assertThat(result.getCaseContext().getPaymentAmountKrw()).isEqualTo(129000L);
    assertThat(result.getCaseContext().getRequestedResolution()).isEqualTo("Original request");
  }

  @Test
  void loadsTheSameReplyForAManuallyRepeatedRun() {
    var run = runs.findOwnedById(11, "test1");
    run.setTriggerType("EMAIL_RECEIVED");
    run.setTriggerKey("23:manual");
    var reply = new CaseEmailMessageResult();
    reply.setMessageId(23L);
    reply.setDirection("INBOUND");
    reply.setBody("The seller has replied.");
    when(messages.findByCaseIdAndMessageId(7, 23)).thenReturn(reply);

    assertThat(service.load("test1", request).getMessages()).containsExactly(reply);
  }

  @Test
  void prefersLatestUserRequirement() {
    when(interactions.findLatestRequirement(7, "requirement:")).thenReturn("Updated request");
    assertThat(service.load("test1", request).getCaseContext().getRequestedResolution())
        .isEqualTo("Updated request");
    verifyNoInteractions(histories);
  }

  @Test
  void hidesFileDataAndReportsEvidenceLimitations() {
    var evidence = new CaseEvidence();
    evidence.setId(9L);
    evidence.setFileData(new byte[] {1, 2, 3});
    evidence.setDescription("Receipt description");
    evidence.setCaseEvidencesAnalysisStatus("PENDING");
    when(evidences.findByCaseIdAndUserId(7, 2)).thenReturn(List.of(evidence));
    var source = service.load("test1", request);
    assertThat(JsonMapper.builder().build().writeValueAsString(source)).doesNotContain("fileData");
    assertThat(source.getLimitations()).isNotEmpty();
    assertThat(source.getEvidences().getFirst().getDescription()).isEqualTo("Receipt description");
  }

  @Test
  void rejectsRunBelongingToAnotherCaseBeforeReadingEmails() {
    runs.findOwnedById(11, "test1").setCaseId(8L);
    assertThatThrownBy(() -> service.load("test1", request)).isInstanceOf(BusinessException.class);
    verifyNoInteractions(messages, evidences, interactions, histories);
  }

  @Test
  void rejectsUnownedRunBeforeReadingCase() {
    when(runs.findOwnedById(11, "test1")).thenReturn(null);
    assertThatThrownBy(() -> service.load("test1", request)).isInstanceOf(BusinessException.class);
    verifyNoInteractions(cases, messages);
  }
}
