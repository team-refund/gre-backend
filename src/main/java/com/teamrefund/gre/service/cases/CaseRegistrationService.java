package com.teamrefund.gre.service.cases;

import com.teamrefund.gre.dao.cases.CaseDao;
import com.teamrefund.gre.dao.cases.CaseStatusHistoryDao;
import com.teamrefund.gre.dto.query.cases.CaseRegistrationResult;
import com.teamrefund.gre.dto.request.cases.CaseRegistrationRequest;
import com.teamrefund.gre.dto.request.cases.CaseRegistrationRequest.CaseType;
import com.teamrefund.gre.entity.cases.Case;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.exception.ErrorCode;
import com.teamrefund.gre.service.auth.ActiveUserService;
import com.teamrefund.gre.service.orchestrator.run.OrchestratorRunService;
import java.net.URI;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

@Service
@RequiredArgsConstructor
public class CaseRegistrationService {
  private static final String REGISTERED = "REGISTERED";
  private static final String ANALYZING = "ANALYZING";
  private static final String CASE_CREATED = "CASE_CREATED";
  private static final int MAX_TITLE_LENGTH = 255;

  private final ActiveUserService activeUserService;
  private final CaseDao caseDao;
  private final CaseStatusHistoryDao caseStatusHistoryDao;
  private final OrchestratorRunService orchestratorRunService;
  private final CaseEvidenceService caseEvidenceService;

  @Transactional
  public CaseRegistrationResult registerCase(String loginId, CaseRegistrationRequest request) {
    return registerCase(loginId, request, List.of());
  }

  @Transactional
  public CaseRegistrationResult registerCase(
      String loginId, CaseRegistrationRequest request, List<MultipartFile> photos) {
    var userId = activeUserService.requireActiveUserId(loginId);
    var purchaseSite = request.getPurchaseSite().strip();
    var merchantName = request.getMerchantName().strip();
    validatePurchaseSite(purchaseSite);

    var refundCase = new Case();
    refundCase.setUserId(userId);
    refundCase.setTitle(createTitle(merchantName, request.getCaseType()));
    refundCase.setCaseType(request.getCaseType().name());
    refundCase.setCasesStatus(REGISTERED);
    refundCase.setMerchantName(merchantName);
    refundCase.setMerchantEmail(request.getMerchantEmail().strip());
    refundCase.setPurchaseSite(purchaseSite);
    refundCase.setOrderNumber(request.getOrderNumber().strip());
    refundCase.setPurchaseDate(request.getPurchaseDate());
    refundCase.setPaymentAmount(request.getPaymentAmount());
    if (caseDao.insertCase(refundCase) != 1 || refundCase.getId() == null) {
      throw new BusinessException(ErrorCode.CASE_REGISTRATION_FAILED);
    }

    long caseId = refundCase.getId();
    if (caseStatusHistoryDao.insertRegistrationHistory(
            caseId, REGISTERED, request.getRequirement().strip())
        != 1) {
      throw new BusinessException(ErrorCode.CASE_REGISTRATION_FAILED);
    }

    if (!photos.isEmpty()) {
      caseEvidenceService.save(loginId, caseId, photos);
    }
    var run = orchestratorRunService.enqueue(caseId, CASE_CREATED, Long.toString(caseId));
    if (run == null) {
      throw new BusinessException(ErrorCode.CASE_REGISTRATION_FAILED);
    }
    // 분석 접수까지 등록 트랜잭션에 포함해 첫 상세 조회에서도 분석 중 상태를 제공합니다.
    if (caseDao.updateStatus(caseId, userId, ANALYZING) != 1
        || caseStatusHistoryDao.insertHistory(caseId, ANALYZING, "사건이 등록되어 분석을 요청했습니다.") != 1) {
      throw new BusinessException(ErrorCode.CASE_REGISTRATION_FAILED);
    }
    return new CaseRegistrationResult(caseId, run.getId());
  }

  private String createTitle(String merchantName, CaseType caseType) {
    var typeLabel =
        switch (caseType) {
          case REFUND_DELAY -> "환불 지연";
          case REFUND_NOT_PROCESSED -> "환불 미처리";
          case DUPLICATE_CHARGE -> "중복 결제";
          case PAYMENT_CORRECTION -> "결제 정정";
        };
    // 긴 판매자명도 제목 컬럼 범위 안에서 유형을 유지하며, 원래 판매자명은 별도 필드에 보존합니다.
    int merchantLength =
        Math.min(
            merchantName.codePointCount(0, merchantName.length()),
            MAX_TITLE_LENGTH - typeLabel.length() - 1);
    return merchantName.substring(0, merchantName.offsetByCodePoints(0, merchantLength))
        + " "
        + typeLabel;
  }

  private void validatePurchaseSite(String purchaseSite) {
    URI uri;
    try {
      uri = URI.create(purchaseSite);
    } catch (IllegalArgumentException exception) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
    if (uri.getHost() == null
        || (!"http".equalsIgnoreCase(uri.getScheme())
            && !"https".equalsIgnoreCase(uri.getScheme()))) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
  }
}
