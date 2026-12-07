package com.teamrefund.gre.controller.cases;

import com.teamrefund.gre.ai.policy.ClauseReview;
import com.teamrefund.gre.ai.policy.PolicyClause;
import com.teamrefund.gre.dto.request.cases.CaseInteractionAnswerRequest;
import com.teamrefund.gre.dto.request.cases.CaseRefundConfirmationRequest;
import com.teamrefund.gre.dto.request.cases.CaseRegistrationRequest;
import com.teamrefund.gre.dto.request.cases.CaseReplyAnalysisRequest;
import com.teamrefund.gre.dto.request.cases.CaseReplyThreadRequest;
import com.teamrefund.gre.dto.request.cases.CaseRequirementUpdateRequest;
import com.teamrefund.gre.dto.response.cases.CaseDetailResponse;
import com.teamrefund.gre.dto.response.cases.CaseDetailResponse.EmailDraftSummary;
import com.teamrefund.gre.dto.response.cases.CaseEvidenceResponse;
import com.teamrefund.gre.dto.response.cases.CaseHistoryPageResponse;
import com.teamrefund.gre.dto.response.cases.CaseInteractionPageResponse;
import com.teamrefund.gre.dto.response.cases.CaseInteractionResponse;
import com.teamrefund.gre.dto.response.cases.CaseListResponse;
import com.teamrefund.gre.dto.response.cases.CaseListResponse.CaseSummary;
import com.teamrefund.gre.dto.response.cases.CasePolicyReviewResponse;
import com.teamrefund.gre.dto.response.cases.CasePolicyReviewResponse.PolicyEvidence;
import com.teamrefund.gre.dto.response.cases.CaseRegistrationResponse;
import com.teamrefund.gre.dto.response.cases.CaseReplyThreadsResponse;
import com.teamrefund.gre.dto.response.cases.CaseRunAcceptedResponse;
import com.teamrefund.gre.dto.response.cases.CaseRunPageResponse;
import com.teamrefund.gre.dto.response.cases.CaseStatusResponse;
import com.teamrefund.gre.dto.response.cases.CaseTotalsResponse;
import com.teamrefund.gre.dto.response.orchestrator.OrchestratorRunResponse;
import com.teamrefund.gre.entity.cases.Case;
import com.teamrefund.gre.entity.cases.CaseEvidence;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.exception.ErrorCode;
import com.teamrefund.gre.service.cases.CaseDeletionService;
import com.teamrefund.gre.service.cases.CaseEvidenceService;
import com.teamrefund.gre.service.cases.CaseInteractionService;
import com.teamrefund.gre.service.cases.CaseLifecycleService;
import com.teamrefund.gre.service.cases.CaseRegistrationService;
import com.teamrefund.gre.service.cases.CaseReplySyncService;
import com.teamrefund.gre.service.cases.CaseRequirementService;
import com.teamrefund.gre.service.cases.CaseResultQueryService;
import com.teamrefund.gre.service.cases.CaseService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.Principal;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.json.JsonMapper;

@RestController
@RequestMapping("/api/cases")
public class CaseController {
  private static final Set<String> IMAGE_TYPES = Set.of("image/jpeg", "image/png");
  private final CaseService caseService;
  private final CaseInteractionService interactionService;
  private final JsonMapper jsonMapper;
  private final CaseRegistrationService caseRegistrationService;
  private final CaseRequirementService caseRequirementService;
  private final CaseResultQueryService resultQueryService;
  private final CaseEvidenceService caseEvidenceService;
  private final long maxFileSize;
  private final CaseLifecycleService lifecycle;
  private final CaseDeletionService caseDeletionService;
  private final CaseReplySyncService replySync;

  public CaseController(
      CaseService caseService,
      CaseInteractionService interactionService,
      JsonMapper jsonMapper,
      CaseRegistrationService caseRegistrationService,
      CaseRequirementService caseRequirementService,
      CaseResultQueryService resultQueryService,
      CaseEvidenceService caseEvidenceService,
      @Value("${gre.evidence.max-file-size:10485760}") long maxFileSize,
      CaseLifecycleService lifecycle,
      CaseDeletionService caseDeletionService,
      CaseReplySyncService replySync) {
    this.caseService = caseService;
    this.interactionService = interactionService;
    this.jsonMapper = jsonMapper;
    this.caseRegistrationService = caseRegistrationService;
    this.caseRequirementService = caseRequirementService;
    this.resultQueryService = resultQueryService;
    this.caseEvidenceService = caseEvidenceService;
    this.maxFileSize = maxFileSize;
    this.lifecycle = lifecycle;
    this.caseDeletionService = caseDeletionService;
    this.replySync = replySync;
  }

  // 새 환불 사건을 등록합니다.
  @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
  public ResponseEntity<CaseRegistrationResponse> createCase(
      Principal principal, @Valid @RequestBody CaseRegistrationRequest request) {
    return createCaseWithEvidence(principal, request, List.of());
  }

  @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
  public ResponseEntity<CaseRegistrationResponse> createCaseWithEvidence(
      Principal principal,
      @Valid @RequestPart("case") CaseRegistrationRequest request,
      @RequestPart("files") List<MultipartFile> photos) {
    validatePurchaseSite(request.getPurchaseSite().strip());
    photos.forEach(this::validatePhoto);
    var result = caseRegistrationService.registerCase(principal.getName(), request, photos);
    return ResponseEntity.accepted()
        .location(URI.create("/api/cases/" + result.getCaseId()))
        .body(new CaseRegistrationResponse(result.getCaseId(), result.getRunId()));
  }

  @GetMapping("/statistics")
  public CaseTotalsResponse getCaseTotals() {
    var totals = caseService.getCaseTotals();
    return new CaseTotalsResponse(totals.getTotalCount(), totals.getFinishedCount());
  }

  // 로그인한 사용자의 사건 목록을 조회합니다.
  @GetMapping
  public CaseListResponse listCases(
      Principal principal,
      @PositiveOrZero @RequestParam(name = "page", defaultValue = "0") int page,
      @Min(1) @Max(100) @RequestParam(name = "size", defaultValue = "20") int size,
      @RequestParam(name = "status", required = false) String status) {
    if (status != null && status.strip().length() > 30) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
    var result =
        caseService.listCases(principal == null ? null : principal.getName(), page, size, status);
    var cases = result.getCases().stream().map(this::toCaseSummary).toList();
    return new CaseListResponse(cases, page, size, result.getTotalElements());
  }

  /** 서비스의 조회 결과를 상세 화면용 DTO로 변환합니다. DB 엔티티는 직접 노출하지 않습니다. */
  @GetMapping("/{caseId}")
  public CaseDetailResponse getCase(
      Principal principal, @Positive @PathVariable("caseId") long caseId) {
    var detail = caseService.getCaseDetail(principal == null ? null : principal.getName(), caseId);
    var item = detail.getRefundCase();
    var latestRun = detail.getLatestRun();
    // 상세 응답에는 초안의 요약만 담고, 본문은 이메일 전용 API에서 조회합니다.
    var drafts =
        detail.getEmailDrafts().stream()
            .map(
                draft ->
                    new EmailDraftSummary(
                        draft.getId(), draft.getSubject(), draft.getStatus(), draft.getUpdatedAt()))
            .toList();
    return new CaseDetailResponse(
        item.getId(),
        item.getTitle(),
        item.getCaseType(),
        item.getCasesStatus(),
        item.getMerchantName(),
        item.getMerchantEmail(),
        item.getPurchaseSite(),
        item.getOrderNumber(),
        item.getPurchaseDate(),
        item.getPaymentAmount(),
        item.getCreatedAt(),
        item.getUpdatedAt(),
        item.getResolvedAt(),
        detail.getRequirement(),
        latestRun == null ? null : new OrchestratorRunResponse(latestRun),
        drafts,
        detail.getEvidences().stream().map(this::toEvidenceResponse).toList());
  }

  private CaseSummary toCaseSummary(Case item) {
    return new CaseSummary(
        item.getId(),
        item.getTitle(),
        item.getCaseType(),
        item.getCasesStatus(),
        item.getMerchantName(),
        item.getCreatedAt(),
        item.getUpdatedAt());
  }

  // 사건 상태 변경 이력을 조회합니다.
  @GetMapping("/{caseId}/histories")
  public CaseHistoryPageResponse listHistories(
      Principal principal,
      @Positive @PathVariable("caseId") long caseId,
      @PositiveOrZero @RequestParam(name = "page", defaultValue = "0") int page,
      @Min(1) @Max(100) @RequestParam(name = "size", defaultValue = "20") int size) {
    var result = resultQueryService.listHistories(principal.getName(), caseId, page, size);
    var items =
        result.getItems().stream()
            .map(
                item ->
                    new CaseHistoryPageResponse.History(
                        item.getId(),
                        item.getCaseId(),
                        item.getCaseTimelineStatus(),
                        item.getDescription(),
                        item.getCreatedAt()))
            .toList();
    return new CaseHistoryPageResponse(items, page, size, result.getTotal());
  }

  // 사진 증빙을 사건에 연결하여 저장합니다. 이미지 분석은 이후 별도로 연결합니다.
  @PostMapping(path = "/{caseId}/evidences", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
  public ResponseEntity<CaseEvidenceResponse> uploadEvidence(
      Principal principal,
      @Positive @PathVariable("caseId") Long caseId,
      @RequestPart("file") MultipartFile file,
      @RequestPart(name = "metadata", required = false) String metadata) {
    validatePhoto(file);
    CaseEvidence saved =
        caseEvidenceService.save(principal.getName(), caseId, List.of(file)).getFirst();
    CaseEvidenceResponse response =
        toEvidenceResponse(caseService.getEvidence(principal.getName(), caseId, saved.getId()));
    return ResponseEntity.status(HttpStatus.CREATED).body(response);
  }

  // 사건에 연결된 증빙 목록을 조회합니다.
  @GetMapping("/{caseId}/evidences")
  public List<CaseEvidenceResponse> listEvidences(
      Principal principal, @Positive @PathVariable("caseId") long caseId) {
    List<CaseEvidence> evidences = caseService.listEvidences(principal.getName(), caseId);
    List<CaseEvidenceResponse> responses = new ArrayList<>();
    for (CaseEvidence evidence : evidences) {
      CaseEvidenceResponse response = toEvidenceResponse(evidence);
      responses.add(response);
    }
    return responses;
  }

  // 증빙 파일의 메타데이터를 조회합니다.
  @GetMapping("/{caseId}/evidences/{evidenceId}")
  public CaseEvidenceResponse getEvidence(
      Principal principal,
      @Positive @PathVariable("caseId") long caseId,
      @Positive @PathVariable("evidenceId") long evidenceId) {
    return toEvidenceResponse(caseService.getEvidence(principal.getName(), caseId, evidenceId));
  }

  // 사진첩에서 사용할 증빙 사진 원본을 반환합니다. 서버 저장 경로는 응답에 포함하지 않습니다.
  @GetMapping("/{caseId}/evidences/{evidenceId}/file")
  public ResponseEntity<Resource> getEvidenceFile(
      Principal principal,
      @Positive @PathVariable("caseId") long caseId,
      @Positive @PathVariable("evidenceId") long evidenceId) {
    var result = caseEvidenceService.getFile(principal.getName(), caseId, evidenceId);
    return ResponseEntity.ok()
        .contentType(MediaType.parseMediaType(result.getContentType()))
        .contentLength(result.getFileSize())
        .cacheControl(CacheControl.noStore())
        .header(
            HttpHeaders.CONTENT_DISPOSITION,
            ContentDisposition.inline()
                .filename(result.getFilename(), StandardCharsets.UTF_8)
                .build()
                .toString())
        .body(result.getFile());
  }

  // 사건에서 사용자 응답이 필요한 요청을 조회합니다.
  @GetMapping("/{caseId}/interactions")
  public CaseInteractionPageResponse listInteractions(
      Principal principal,
      @Positive @PathVariable("caseId") long caseId,
      @Pattern(regexp = "PENDING|ANSWERED|CANCELLED")
          @RequestParam(name = "status", required = false)
          String status,
      @PositiveOrZero @RequestParam(name = "page", defaultValue = "0") int page,
      @Min(1) @Max(100) @RequestParam(name = "size", defaultValue = "20") int size) {
    var result = interactionService.list(principal.getName(), caseId, status, page, size);
    var items =
        result.getItems().stream()
            .map(
                item ->
                    new CaseInteractionResponse(
                        item.getId(),
                        item.getCaseId(),
                        item.getRunId(),
                        item.getInteractionType(),
                        item.getCaseInteractionsStatus(),
                        item.getPrompt(),
                        item.getOptions() == null ? null : jsonMapper.readTree(item.getOptions()),
                        item.getResponse() == null ? null : jsonMapper.readTree(item.getResponse()),
                        item.getCreatedAt(),
                        item.getRespondedAt()))
            .toList();
    return new CaseInteractionPageResponse(items, page, size, result.getTotal());
  }

  @PostMapping("/{caseId}/interactions/{interactionId}/answer")
  public ResponseEntity<CaseRunAcceptedResponse> answerInteraction(
      Principal principal,
      @Positive @PathVariable("caseId") long caseId,
      @Positive @PathVariable("interactionId") long interactionId,
      @Valid @RequestBody CaseInteractionAnswerRequest request) {
    if (request.getResponse().isNull() || request.getResponse().toString().length() > 20_000) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
    var run = interactionService.answer(principal.getName(), caseId, interactionId, request);
    return ResponseEntity.accepted()
        .body(new CaseRunAcceptedResponse(run.getId(), run.getOrchestratorRunsStatus()));
  }

  @PostMapping("/{caseId}/runs")
  public ResponseEntity<CaseRunAcceptedResponse> submitRequirementUpdate(
      Principal principal,
      @Positive @PathVariable("caseId") long caseId,
      @Valid @RequestBody CaseRequirementUpdateRequest request) {
    var run =
        caseRequirementService.submitRequirementUpdate(
            principal.getName(), caseId, request.getRequestKey(), request.getRequirement());
    return ResponseEntity.accepted()
        .body(new CaseRunAcceptedResponse(run.getId(), run.getOrchestratorRunsStatus()));
  }

  // 사건의 AI 실행 이력을 조회합니다.
  @GetMapping("/{caseId}/runs")
  public CaseRunPageResponse listRuns(
      Principal principal,
      @Positive @PathVariable("caseId") long caseId,
      @PositiveOrZero @RequestParam(name = "page", defaultValue = "0") int page,
      @Min(1) @Max(100) @RequestParam(name = "size", defaultValue = "20") int size) {
    var result = lifecycle.listRuns(principal.getName(), caseId, page, size);
    return new CaseRunPageResponse(
        result.items().stream().map(OrchestratorRunResponse::new).toList(),
        page,
        size,
        result.total());
  }

  // 사건의 정책 근거와 검토 결과를 조회합니다.
  @GetMapping("/{caseId}/policy-evidences")
  public CasePolicyReviewResponse listPolicyEvidences(
      Principal principal,
      @Positive @PathVariable("caseId") long caseId,
      @Positive @RequestParam(name = "runId", required = false) Long runId) {
    var result = resultQueryService.getPolicyReview(principal.getName(), caseId, runId);
    var run = result.getRun();
    var review = result.getReview();
    var reviews =
        review == null || review.getReviews() == null
            ? List.<ClauseReview>of()
            : review.getReviews();
    var items =
        review == null || review.getClauses() == null
            ? List.<PolicyEvidence>of()
            : review.getClauses().stream()
                .map(clause -> toPolicyEvidence(clause, reviews))
                .toList();
    return new CasePolicyReviewResponse(
        caseId,
        run == null ? null : run.getId(),
        run == null ? null : run.getOrchestratorRunsStatus(),
        run == null ? null : run.getCompletedAt(),
        review == null ? null : review.getPolicyRagResultId(),
        review == null || review.getSearchStatus() == null ? null : review.getSearchStatus().name(),
        review == null ? null : review.getSearchNote(),
        review == null ? null : review.getEvidenceGaps(),
        items);
  }

  /** Run 스냅샷의 정책 원문과 조항별 판단을 chunkId로 연결해 화면 DTO로 변환합니다. */
  private PolicyEvidence toPolicyEvidence(PolicyClause clause, List<ClauseReview> reviews) {
    var review =
        reviews.stream()
            .filter(item -> Objects.equals(item.getChunkId(), clause.getChunkId()))
            .findFirst()
            .orElse(null);
    return new PolicyEvidence(
        clause.getChunkId(),
        clause.getPolicyName(),
        clause.getOriginalTextEn(),
        clause.getOfficialUrl(),
        review == null || review.getApplicability() == null
            ? null
            : review.getApplicability().name(),
        review == null ? null : review.getReason(),
        review == null ? null : review.getMissingInformation());
  }

  // 판매자 회신 분석과 사건 재판단을 요청합니다.
  @PostMapping("/{caseId}/replies/analyze")
  public ResponseEntity<CaseRunAcceptedResponse> analyzeReply(
      Principal principal,
      @Positive @PathVariable("caseId") long caseId,
      @Valid @RequestBody CaseReplyAnalysisRequest request) {
    var run = lifecycle.analyzeSelectedReply(principal.getName(), caseId, request.getMessageId());
    return ResponseEntity.accepted()
        .body(new CaseRunAcceptedResponse(run.getId(), run.getOrchestratorRunsStatus()));
  }

  @PostMapping("/{caseId}/replies/check")
  public ResponseEntity<CaseRunAcceptedResponse> checkReply(
      Principal principal, @Positive @PathVariable("caseId") long caseId) {
    var run = replySync.check(principal.getName(), caseId);
    if (run == null) {
      return ResponseEntity.noContent().build();
    }
    return ResponseEntity.accepted()
        .body(new CaseRunAcceptedResponse(run.getId(), run.getOrchestratorRunsStatus()));
  }

  @GetMapping("/{caseId}/replies/threads")
  public CaseReplyThreadsResponse listReplyThreads(
      Principal principal,
      @Positive @PathVariable("caseId") long caseId,
      @RequestParam(name = "pageToken", required = false) String pageToken) {
    var result = replySync.listCandidates(principal.getName(), caseId, pageToken);
    return new CaseReplyThreadsResponse(
        result.getMessages().stream()
            .map(
                item ->
                    new CaseReplyThreadsResponse.Message(
                        item.getMessageId(),
                        item.getThreadId(),
                        item.getFrom(),
                        item.getSubject(),
                        item.getReceivedAt()))
            .toList(),
        result.getNextPageToken());
  }

  @PostMapping("/{caseId}/replies/threads")
  public ResponseEntity<CaseRunAcceptedResponse> analyzeReplyThread(
      Principal principal,
      @Positive @PathVariable("caseId") long caseId,
      @Valid @RequestBody CaseReplyThreadRequest request) {
    var run =
        replySync.analyzeSelectedThread(
            principal.getName(), caseId, request.getThreadId(), request.getMessageId());
    return ResponseEntity.accepted()
        .body(new CaseRunAcceptedResponse(run.getId(), run.getOrchestratorRunsStatus()));
  }

  // 사용자가 확인한 환불 결과를 제출합니다.
  @PostMapping("/{caseId}/refund-confirmation")
  public CaseStatusResponse confirmRefund(
      Principal principal,
      @Positive @PathVariable("caseId") long caseId,
      @Valid @RequestBody CaseRefundConfirmationRequest request) {
    var item = lifecycle.confirmRefund(principal.getName(), caseId, request.getRefunded());
    return new CaseStatusResponse(item.getId(), item.getCasesStatus());
  }

  @DeleteMapping("/{caseId}")
  public ResponseEntity<Void> deleteCase(
      Principal principal, @Positive @PathVariable("caseId") long caseId) {
    caseDeletionService.deleteCase(principal.getName(), caseId);
    return ResponseEntity.noContent().build();
  }

  // 환불 확인 이후 사건을 종료합니다.
  @PostMapping("/{caseId}/close")
  public CaseStatusResponse closeCase(
      Principal principal, @Positive @PathVariable("caseId") long caseId) {
    var item = lifecycle.closeCase(principal.getName(), caseId);
    return new CaseStatusResponse(item.getId(), item.getCasesStatus());
  }

  private CaseEvidenceResponse toEvidenceResponse(CaseEvidence evidence) {
    CaseEvidenceResponse response = new CaseEvidenceResponse();
    response.setId(evidence.getId());
    response.setCaseId(evidence.getCaseId());
    response.setEvidenceType(evidence.getEvidenceType());
    response.setDescription(evidence.getDescription());
    response.setFilename(evidence.getFilename());
    response.setFileSize(evidence.getFileSize());
    response.setContentType(evidence.getContentType());
    response.setAnalysisStatus(evidence.getCaseEvidencesAnalysisStatus());
    response.setCreatedAt(evidence.getCreatedAt());
    response.setUpdatedAt(evidence.getUpdatedAt());
    return response;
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

  private void validatePhoto(MultipartFile photo) {
    if (photo == null
        || photo.isEmpty()
        || photo.getSize() > maxFileSize
        || photo.getContentType() == null
        || !IMAGE_TYPES.contains(photo.getContentType())) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
  }
}
