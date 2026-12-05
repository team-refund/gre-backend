package com.teamrefund.gre.service.cases;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.teamrefund.gre.dao.cases.CaseDao;
import com.teamrefund.gre.dao.cases.CaseStatusHistoryDao;
import com.teamrefund.gre.dto.request.cases.CaseRegistrationRequest;
import com.teamrefund.gre.entity.cases.Case;
import com.teamrefund.gre.entity.orchestrator.OrchestratorRun;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.exception.ErrorCode;
import com.teamrefund.gre.service.auth.ActiveUserService;
import com.teamrefund.gre.service.orchestrator.run.OrchestratorRunService;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.json.JsonMapper;

class CaseRegistrationServiceTest {
  private final ActiveUserService users = mock(ActiveUserService.class);
  private final CaseDao cases = mock(CaseDao.class);
  private final CaseStatusHistoryDao histories = mock(CaseStatusHistoryDao.class);
  private final OrchestratorRunService runs = mock(OrchestratorRunService.class);
  private final CaseEvidenceService evidence = mock(CaseEvidenceService.class);
  private final CaseRegistrationService service =
      new CaseRegistrationService(users, cases, histories, runs, evidence);

  private CaseRegistrationRequest request() {
    return JsonMapper.builder()
        .build()
        .readValue(
            """
        {"caseType":"REFUND_DELAY","merchantName":"Seller","merchantEmail":"seller@example.com",
        "purchaseSite":"https://www.ebay.com","orderNumber":"ORDER-1","purchaseDate":"2026-11-10",
        "paymentAmount":129000,"requirement":"환불 지연을 확인해 주세요."}
        """,
            CaseRegistrationRequest.class);
  }

  @BeforeEach
  void prepare() {
    when(users.requireActiveUserId("test1")).thenReturn(5L);
    when(cases.insertCase(any()))
        .thenAnswer(
            call -> {
              Case item = call.getArgument(0);
              item.setId(14L);
              return 1;
            });
    when(histories.insertRegistrationHistory(eq(14L), eq("REGISTERED"), anyString())).thenReturn(1);
    var run = new OrchestratorRun();
    run.setId(24L);
    when(runs.enqueue(14, "CASE_CREATED", "14")).thenReturn(run);
    when(cases.updateStatus(14, 5, "ANALYZING")).thenReturn(1);
    when(histories.insertHistory(eq(14L), eq("ANALYZING"), anyString())).thenReturn(1);
  }

  @Test
  void registersCaseAndRunThenTransitionsCaseToAnalyzingWithHistory() {
    var result = service.registerCase("test1", request());
    assertThat(result.getCaseId()).isEqualTo(14L);
    assertThat(result.getRunId()).isEqualTo(24L);
    var order = inOrder(cases, histories, runs);
    order
        .verify(cases)
        .insertCase(
            argThat(
                item ->
                    "REGISTERED".equals(item.getCasesStatus())
                        && "Seller 환불 지연·미처리".equals(item.getTitle())));
    order.verify(histories).insertRegistrationHistory(eq(14L), eq("REGISTERED"), anyString());
    order.verify(runs).enqueue(14, "CASE_CREATED", "14");
    order.verify(cases).updateStatus(14, 5, "ANALYZING");
    order.verify(histories).insertHistory(eq(14L), eq("ANALYZING"), anyString());
  }

  @Test
  void savesAllAttachedPhotosBeforeEnqueuingFirstRun() {
    List<MultipartFile> photos =
        List.of(
            new MockMultipartFile("files", "one.png", "image/png", new byte[] {1}),
            new MockMultipartFile("files", "two.png", "image/png", new byte[] {2}));

    var result = service.registerCase("test1", request(), photos);

    assertThat(result.getRunId()).isEqualTo(24L);
    var order = inOrder(cases, evidence, runs);
    order.verify(cases).insertCase(any());
    order.verify(evidence).save("test1", 14, photos);
    order.verify(runs).enqueue(14, "CASE_CREATED", "14");
  }

  @Test
  void doesNotEnqueueRunWhenSavingPhotosFails() {
    List<MultipartFile> photos =
        List.of(new MockMultipartFile("files", "one.png", "image/png", new byte[] {1}));
    when(evidence.save("test1", 14, photos))
        .thenThrow(new BusinessException(ErrorCode.CASE_EVIDENCE_SAVE_FAILED));

    assertThatThrownBy(() -> service.registerCase("test1", request(), photos))
        .isInstanceOf(BusinessException.class);
    verifyNoInteractions(runs);
  }

  @Test
  void failsRegistrationWhenAnalyzingStateCannotBeSaved() {
    when(cases.updateStatus(14, 5, "ANALYZING")).thenReturn(0);
    assertThatThrownBy(() -> service.registerCase("test1", request()))
        .isInstanceOfSatisfying(
            BusinessException.class,
            error ->
                assertThat(error.getErrorCode()).isEqualTo(ErrorCode.CASE_REGISTRATION_FAILED));
    verify(histories, never()).insertHistory(eq(14L), eq("ANALYZING"), anyString());
  }

  @Test
  void preservesCaseTypeInLongTitleWithoutChangingMerchantName() {
    var request = request();
    request.setMerchantName("상".repeat(255));
    service.registerCase("test1", request);
    verify(cases)
        .insertCase(
            argThat(
                item ->
                    item.getTitle().length() == 255
                        && item.getTitle().endsWith(" 환불 지연·미처리")
                        && item.getMerchantName().equals(request.getMerchantName())));
  }

  @Test
  void failsRegistrationWhenAnalyzingHistoryCannotBeSaved() {
    when(histories.insertHistory(eq(14L), eq("ANALYZING"), anyString())).thenReturn(0);
    assertThatThrownBy(() -> service.registerCase("test1", request()))
        .isInstanceOf(BusinessException.class);
  }
}
