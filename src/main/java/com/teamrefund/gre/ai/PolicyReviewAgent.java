package com.teamrefund.gre.ai;

import com.teamrefund.gre.ai.orchestrator.AgentExecutionContext;
import com.teamrefund.gre.ai.policy.ClauseReview;
import com.teamrefund.gre.ai.policy.PolicyApplicability;
import com.teamrefund.gre.ai.policy.PolicyClause;
import com.teamrefund.gre.ai.policy.PolicyReviewRequest;
import com.teamrefund.gre.ai.policy.PolicyReviewResult;
import com.teamrefund.gre.ai.policy.PolicySearchStatus;
import com.teamrefund.gre.dao.policy.PolicyRagResultDao;
import com.teamrefund.gre.dto.response.policy.PolicyRagModelResponse;
import com.teamrefund.gre.dto.response.policy.PolicyRagResponse;
import com.teamrefund.gre.dto.response.policy.PolicyRagResponse.Clause;
import com.teamrefund.gre.dto.response.policy.PolicyRagResponse.Review;
import com.teamrefund.gre.dto.response.policy.PolicyRagResponse.SearchStatus;
import com.teamrefund.gre.entity.policy.PolicyRagResult;
import com.teamrefund.gre.entity.policy.StoredPolicyReview;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.exception.ErrorCode;
import com.teamrefund.gre.tool.PolicySearchState;
import com.teamrefund.gre.tool.PolicySearchTool;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.Value;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.ai.document.Document;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

@Component
@Slf4j
public class PolicyReviewAgent {
  private final ChatClient chatClient;
  private final PolicySearchTool policySearchTool;
  private final PolicyRagResultDao policyRagResultDao;
  private final String reviewPrompt;
  // DTO 필드에서 JSON 출력 형식을 만들고, 응답 JSON을 같은 DTO로 변환한다.
  private final BeanOutputConverter<PolicyRagModelResponse> responseConverter =
      new BeanOutputConverter<>(PolicyRagModelResponse.class);

  public PolicyReviewAgent(
      ChatClient.Builder chatClientBuilder,
      PolicySearchTool policySearchTool,
      PolicyRagResultDao policyRagResultDao)
      throws IOException {
    this.chatClient =
        chatClientBuilder.clone().defaultOptions(OpenAiChatOptions.builder().maxRetries(2)).build();
    this.policySearchTool = policySearchTool;
    this.policyRagResultDao = policyRagResultDao;
    this.reviewPrompt =
        new ClassPathResource("prompts/policy-review.txt")
            .getContentAsString(StandardCharsets.UTF_8);
  }

  // ==================== 운영 진입점 ====================

  /** 사건 검토, DB 저장, 오케스트레이터 결과 반환을 순서대로 수행한다. */
  public PolicyReviewResult reviewAndSave(
      PolicyReviewRequest policyReviewRequest, AgentExecutionContext agentExecutionContext) {
    long caseId = agentExecutionContext.getCaseId();
    PolicyRagResponse policyRagResponse = reviewPolicy(policyReviewRequest.getCaseAnalysis());
    return saveReviewResult(policyRagResponse, caseId);
  }

  /** 모델 호출이 끝난 결과만 저장합니다. 지휘자는 별도 트랜잭션에서 취소 여부를 확인한 뒤 호출합니다. */
  public PolicyReviewResult saveReviewResult(PolicyRagResponse response, long caseId) {
    return createOrchestratorResult(saveReview(response, caseId));
  }

  public Long reviewAndSave(String caseAnalysis) {
    PolicyRagResponse policyRagResponse = reviewPolicy(caseAnalysis);
    return saveReview(policyRagResponse, null).getId();
  }

  // ==================== 공통 처리 · 모델 호출 → 검색 확인 → 검토 검증 ====================

  public PolicyRagResponse reviewPolicy(String caseAnalysis) {
    log.info("RAG 에이전트 실행 시작");
    List<Document> retrievedChunks = new ArrayList<>();
    List<String> searchQueries = new ArrayList<>();
    PolicySearchState searchCompleted = new PolicySearchState();

    String modelResponseJson =
        callReviewModel(caseAnalysis, retrievedChunks, searchQueries, searchCompleted);

    validateSearch(searchQueries, searchCompleted);
    if (retrievedChunks.isEmpty()) {
      log.info("RAG 검토 완료. searchStatus={}", SearchStatus.POLICY_NOT_FOUND);
      return new PolicyRagResponse(
          SearchStatus.POLICY_NOT_FOUND,
          "검색된 정책·안내문이 없어 판매자에게 교환·환불을 요구할 정책 근거를 찾지 못했습니다.",
          List.of(),
          List.of(),
          null,
          List.of());
    }

    PolicyRagModelResponse policyRagModelResponse = readModelResponse(modelResponseJson);
    restoreChunkIds(policyRagModelResponse, retrievedChunks);
    validateReviews(policyRagModelResponse, retrievedChunks);
    return createReviewResponse(policyRagModelResponse, retrievedChunks);
  }

  private String callReviewModel(
      String caseAnalysis,
      List<Document> retrievedChunks,
      List<String> searchQueries,
      PolicySearchState searchCompleted) {
    return chatClient
        .prompt()
        .tools(policySearchTool)
        .toolContext(
            Map.of(
                PolicySearchTool.CHUNKS, retrievedChunks,
                PolicySearchTool.QUERIES, searchQueries,
                PolicySearchTool.SEARCH_COMPLETED, searchCompleted))
        .system(reviewPrompt)
        // getFormat()은 PolicyRagModelResponse 구조에 맞는 JSON 작성 지시를 모델에 전달한다.
        .user("사건정리 AI의 구조화 결과:\n" + caseAnalysis + "\n\n" + responseConverter.getFormat())
        .call()
        .content();
  }

  private PolicyRagModelResponse readModelResponse(String modelResponseJson) {
    if (modelResponseJson == null) {
      return null;
    }
    // 검색 완료와 0건 처리가 끝난 뒤에만 JSON을 Java 객체로 읽는다.
    // 코드 블록 제거와 JSON 필드 매핑은 변환기가 처리하며, 변환 실패는 호출자에게 전파한다.
    return responseConverter.convert(modelResponseJson);
  }

  private void validateSearch(List<String> searchQueries, PolicySearchState searchCompleted) {
    if (searchQueries.isEmpty()) {
      log.warn("RAG 검토 응답 검증 실패. reason=SEARCH_NOT_CALLED");
      throw new BusinessException(ErrorCode.POLICY_REVIEW_FAILED);
    }
    if (!searchCompleted.isCompleted()) {
      log.warn("RAG 정책 검색이 정상 완료되지 않았습니다.");
      throw new BusinessException(ErrorCode.POLICY_SEARCH_FAILED);
    }
  }

  private void restoreChunkIds(PolicyRagModelResponse response, List<Document> retrievedChunks) {
    if (response == null || response.getReviews() == null) {
      return;
    }
    Map<String, String> chunkIds = new LinkedHashMap<>();
    for (int index = 0; index < retrievedChunks.size(); index++) {
      chunkIds.put("C" + (index + 1), retrievedChunks.get(index).getId());
    }
    for (Review review : response.getReviews()) {
      if (review == null || !chunkIds.containsKey(review.getChunkId())) {
        throw new BusinessException(ErrorCode.POLICY_REVIEW_FAILED);
      }
      review.setChunkId(chunkIds.get(review.getChunkId()));
    }
  }

  private void validateReviews(
      PolicyRagModelResponse policyRagModelResponse, List<Document> retrievedChunks) {
    if (policyRagModelResponse == null
        || policyRagModelResponse.getSearchStatus() == null
        || policyRagModelResponse.getReviews() == null
        || policyRagModelResponse.getReviews().size() != retrievedChunks.size()) {
      log.warn("RAG 검토 응답 검증 실패. reason=RESPONSE_SHAPE");
      throw new BusinessException(ErrorCode.POLICY_REVIEW_FAILED);
    }

    Set<String> retrievedChunkIds = new HashSet<>();
    for (Document chunk : retrievedChunks) {
      retrievedChunkIds.add(chunk.getId());
    }
    Set<String> reviewedChunkIds = new HashSet<>();
    for (Review clauseReview : policyRagModelResponse.getReviews()) {
      if (clauseReview == null) {
        log.warn("RAG 검토 응답 검증 실패. reason=MISSING_REVIEW");
        throw new BusinessException(ErrorCode.POLICY_REVIEW_FAILED);
      }
      if (clauseReview.getApplicability() == null) {
        log.warn(
            "RAG 검토 응답 검증 실패. reason=MISSING_APPLICABILITY, chunkId={}", clauseReview.getChunkId());
        throw new BusinessException(ErrorCode.POLICY_REVIEW_FAILED);
      }
      if (clauseReview.getReason() == null || clauseReview.getReason().isBlank()) {
        log.warn("RAG 검토 응답 검증 실패. reason=MISSING_REASON, chunkId={}", clauseReview.getChunkId());
        throw new BusinessException(ErrorCode.POLICY_REVIEW_FAILED);
      }
      reviewedChunkIds.add(clauseReview.getChunkId());
    }

    if (!reviewedChunkIds.equals(retrievedChunkIds)) {
      log.warn(
          "RAG 검토 응답 검증 실패. reason=CHUNK_ID_MISMATCH, expectedIds={}, actualUniqueIds={}",
          retrievedChunkIds.size(),
          reviewedChunkIds.size());
      throw new BusinessException(ErrorCode.POLICY_REVIEW_FAILED);
    }
  }

  private PolicyRagResponse createReviewResponse(
      PolicyRagModelResponse policyRagModelResponse, List<Document> retrievedChunks) {
    List<Clause> clauses = new ArrayList<>();
    List<Double> similarityScores = new ArrayList<>();
    for (Document chunk : retrievedChunks) {
      Clause clause = new Clause();
      clause.setChunkId(chunk.getId());
      clause.setPolicyName((String) chunk.getMetadata().get("policyTitle"));
      clause.setOriginalTextEn(chunk.getText());
      clause.setOfficialUrl((String) chunk.getMetadata().get("sourceUrl"));
      clauses.add(clause);
      similarityScores.add(chunk.getScore());
    }

    log.info(
        "RAG 검토 완료. searchStatus={}, reviewCount={}",
        policyRagModelResponse.getSearchStatus(),
        policyRagModelResponse.getReviews().size());
    return new PolicyRagResponse(
        policyRagModelResponse.getSearchStatus(),
        policyRagModelResponse.getSearchNote(),
        clauses,
        policyRagModelResponse.getReviews(),
        policyRagModelResponse.getEvidenceGaps(),
        similarityScores);
  }

  // ==================== 공통 처리 · DB 저장 ====================

  private PolicyRagResult saveReview(PolicyRagResponse policyRagResponse, Long caseId) {
    StoredPolicyReview storedPolicyReview = new StoredPolicyReview();
    storedPolicyReview.setCaseId(caseId);
    storedPolicyReview.setSearchStatus(policyRagResponse.getSearchStatus());
    storedPolicyReview.setSearchNote(policyRagResponse.getSearchNote());
    storedPolicyReview.setSimilarityScores(policyRagResponse.getSimilarityScores());
    storedPolicyReview.setClauses(policyRagResponse.getClauses());
    storedPolicyReview.setEvidenceGaps(policyRagResponse.getEvidenceGaps());

    List<StoredPolicyReview.ClauseReview> storedClauseReviews = new ArrayList<>();
    for (Review clauseReview : policyRagResponse.getReviews()) {
      storedClauseReviews.add(
          new StoredPolicyReview.ClauseReview(
              clauseReview.getChunkId(),
              clauseReview.getApplicability(),
              clauseReview.getReason(),
              clauseReview.getMissingInformation()));
    }
    storedPolicyReview.setReviews(storedClauseReviews);

    PolicyRagResult policyRagResult = new PolicyRagResult();
    policyRagResult.setReviewResult(storedPolicyReview);
    log.info("RAG 결과 DB 저장 시작");
    if (policyRagResultDao.insert(policyRagResult) != 1 || policyRagResult.getId() == null) {
      throw new BusinessException(ErrorCode.POLICY_RESULT_SAVE_FAILED);
    }
    log.info("RAG 결과 DB 저장 완료. policyRagResultId={}", policyRagResult.getId());
    return policyRagResult;
  }

  // ==================== 공통 처리 · 오케스트레이터 결과 조립 ====================

  private PolicyReviewResult createOrchestratorResult(PolicyRagResult policyRagResult) {
    StoredPolicyReview storedPolicyReview = policyRagResult.getReviewResult();
    List<PolicyClause> policyClauses = new ArrayList<>();
    for (Clause clause : storedPolicyReview.getClauses()) {
      policyClauses.add(
          new PolicyClause(
              clause.getChunkId(), clause.getPolicyName(),
              clause.getOriginalTextEn(), clause.getOfficialUrl()));
    }

    List<ClauseReview> clauseReviews = new ArrayList<>();
    for (StoredPolicyReview.ClauseReview storedClauseReview : storedPolicyReview.getReviews()) {
      PolicyApplicability applicability = null;
      if (storedClauseReview.getApplicability() != null) {
        applicability = PolicyApplicability.valueOf(storedClauseReview.getApplicability().name());
      }
      clauseReviews.add(
          new ClauseReview(
              storedClauseReview.getChunkId(),
              applicability,
              storedClauseReview.getReason(),
              storedClauseReview.getMissingInformation()));
    }

    PolicySearchStatus searchStatus = null;
    if (storedPolicyReview.getSearchStatus() != null) {
      searchStatus = PolicySearchStatus.valueOf(storedPolicyReview.getSearchStatus().name());
    }
    return new PolicyReviewResult(
        storedPolicyReview.getCaseId(),
        policyRagResult.getId(),
        searchStatus,
        storedPolicyReview.getSearchNote(),
        policyClauses,
        clauseReviews,
        storedPolicyReview.getEvidenceGaps(),
        storedPolicyReview.getSimilarityScores());
  }

  // ==================== RAG 테스트 API 지원 ====================

  /** Postman 검증 API에 검토 결과와 저장 ID를 함께 반환한다. */
  public SavedReview reviewAndSaveResult(String caseAnalysis) {
    PolicyRagResponse policyRagResponse = reviewPolicy(caseAnalysis);
    PolicyRagResult policyRagResult = saveReview(policyRagResponse, null);
    return new SavedReview(policyRagResult.getId(), policyRagResponse);
  }

  @Value
  public static class SavedReview {
    Long id;
    PolicyRagResponse review;
  }
}
