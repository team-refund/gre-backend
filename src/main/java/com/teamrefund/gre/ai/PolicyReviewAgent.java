package com.teamrefund.gre.ai;

import com.teamrefund.gre.dao.policy.PolicyRagResultDao;
import com.teamrefund.gre.dto.response.policy.PolicyRagModelResponse;
import com.teamrefund.gre.dto.response.policy.PolicyRagResponse;
import com.teamrefund.gre.dto.response.policy.PolicyRagResponse.Clause;
import com.teamrefund.gre.dto.response.policy.PolicyRagResponse.Review;
import com.teamrefund.gre.dto.response.policy.PolicyRagResponse.SearchStatus;
import com.teamrefund.gre.entity.policy.PolicyRagResult;
import com.teamrefund.gre.entity.policy.PolicyReviewResult;
import com.teamrefund.gre.entity.policy.PolicyReviewResult.ClauseReview;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.exception.ErrorCode;
import com.teamrefund.gre.tool.PolicySearchTool;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.Value;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.document.Document;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

@Component
@Slf4j
public class PolicyReviewAgent {
  private final ChatClient chatClient;
  private final PolicySearchTool policySearchTool;
  private final PolicyRagResultDao policyRagResultDao;
  private final String reviewPrompt;

  public PolicyReviewAgent(
      ChatClient.Builder chatClientBuilder,
      PolicySearchTool policySearchTool,
      PolicyRagResultDao policyRagResultDao)
      throws IOException {
    this.chatClient = chatClientBuilder.build();
    this.policySearchTool = policySearchTool;
    this.policyRagResultDao = policyRagResultDao;
    this.reviewPrompt =
        new ClassPathResource("prompt/policy-review.txt")
            .getContentAsString(StandardCharsets.UTF_8);
  }

  public Long reviewAndSave(String caseAnalysis) {
    return saveReview(reviewPolicy(caseAnalysis));
  }

  private Long saveReview(PolicyRagResponse response) {
    PolicyReviewResult reviewResult = new PolicyReviewResult();
    reviewResult.setClauses(response.getClauses());
    reviewResult.setReviews(
        response.getReviews().stream()
            .map(review -> new ClauseReview(review.getChunkId(), review.getMissingInformation()))
            .toList());
    reviewResult.setEvidenceGaps(response.getEvidenceGaps());
    PolicyRagResult result = new PolicyRagResult();
    result.setReviewResult(reviewResult);

    log.info("RAG 결과 DB 저장 시작");
    if (policyRagResultDao.insert(result) != 1 || result.getId() == null) {
      throw new BusinessException(ErrorCode.POLICY_RESULT_SAVE_FAILED);
    }
    log.info("RAG 결과 DB 저장 완료. policyRagResultId={}", result.getId());
    return result.getId();
  }

  public PolicyRagResponse reviewPolicy(String caseAnalysis) {
    log.info("RAG 에이전트 실행 시작");
    List<Document> chunks = new ArrayList<>();
    List<String> queries = new ArrayList<>();
    var searchCompleted = new AtomicBoolean();
    var response =
        chatClient
            .prompt()
            .tools(policySearchTool)
            .toolContext(
                Map.of(
                    PolicySearchTool.CHUNKS, chunks,
                    PolicySearchTool.QUERIES, queries,
                    PolicySearchTool.SEARCH_COMPLETED, searchCompleted))
            .system(reviewPrompt)
            .user("사건정리 AI의 구조화 결과:\n" + caseAnalysis)
            .call()
            .responseEntity(PolicyRagModelResponse.class);
    if (queries.isEmpty()) {
      log.warn("RAG 검토 응답 검증 실패. reason=SEARCH_NOT_CALLED");
      throw new BusinessException(ErrorCode.POLICY_REVIEW_FAILED);
    }
    if (!searchCompleted.get()) {
      log.warn("RAG 정책 검색이 정상 완료되지 않았습니다.");
      throw new BusinessException(ErrorCode.POLICY_SEARCH_FAILED);
    }
    if (chunks.isEmpty()) {
      log.info("RAG 검토 완료. searchStatus={}", SearchStatus.POLICY_NOT_FOUND);
      // 검색 상태와 요약은 결과가 없는 경우에도 테스트 응답에 표시한다.
      return new PolicyRagResponse(
          SearchStatus.POLICY_NOT_FOUND,
          "검색된 정책·안내문이 없어 판매자에게 교환·환불을 요구할 정책 근거를 찾지 못했습니다.",
          List.of(),
          List.of(),
          null,
          List.of());
    }

    // 유사도 점수는 RAG 테스트 응답의 검색 품질 확인에 사용한다.
    List<Double> similarityScores = new ArrayList<>();
    List<Clause> clauses = new ArrayList<>();
    Set<String> retrievedChunkIds = new HashSet<>();
    for (Document chunk : chunks) {
      retrievedChunkIds.add(chunk.getId());
      similarityScores.add(chunk.getScore());
      var metadata = chunk.getMetadata();
      Clause clause = new Clause();
      clause.setChunkId(chunk.getId());
      clause.setPolicyName((String) metadata.get("policyTitle"));
      clause.setOriginalTextEn(chunk.getText());
      clause.setOfficialUrl((String) metadata.get("sourceUrl"));
      clauses.add(clause);
    }

    PolicyRagModelResponse modelResponse = response.entity();
    if (modelResponse == null
        || modelResponse.getReviews() == null
        || modelResponse.getReviews().size() != chunks.size()) {
      log.warn(
          "RAG 검토 응답 검증 실패. reason=RESPONSE_SHAPE, hasResponse={}, expectedReviews={}, actualReviews={}",
          modelResponse != null,
          chunks.size(),
          modelResponse == null || modelResponse.getReviews() == null
              ? null
              : modelResponse.getReviews().size());
      throw new BusinessException(ErrorCode.POLICY_REVIEW_FAILED);
    }

    List<Review> reviews = modelResponse.getReviews();
    Set<String> reviewedChunkIds = new HashSet<>();
    for (Review review : reviews) {
      if (review == null) {
        log.warn("RAG 검토 응답 검증 실패. reason=MISSING_REVIEW");
        throw new BusinessException(ErrorCode.POLICY_REVIEW_FAILED);
      }
      reviewedChunkIds.add(review.getChunkId());
    }

    if (!reviewedChunkIds.equals(retrievedChunkIds)) {
      long matchedChunkCount =
          retrievedChunkIds.stream().filter(reviewedChunkIds::contains).count();
      log.warn(
          "RAG 검토 응답 검증 실패. reason=CHUNK_ID_MISMATCH, expectedIds={}, actualUniqueIds={}, matchedIds={}",
          retrievedChunkIds.size(),
          reviewedChunkIds.size(),
          matchedChunkCount);
      throw new BusinessException(ErrorCode.POLICY_REVIEW_FAILED);
    }
    log.info(
        "RAG 검토 완료. searchStatus={}, reviewCount={}",
        modelResponse.getSearchStatus(),
        reviews.size());
    // 검색 상태, 요약, 조항별 적용 여부와 판단 근거는 테스트 응답에 사용한다.
    return new PolicyRagResponse(
        modelResponse.getSearchStatus(),
        modelResponse.getSearchNote(),
        clauses,
        reviews,
        modelResponse.getEvidenceGaps(),
        similarityScores);
  }

  /** RAG 테스트 API에서 방금 실행한 검토 결과와 저장 ID를 함께 반환한다. */
  public SavedReview reviewAndSaveResult(String caseAnalysis) {
    PolicyRagResponse response = reviewPolicy(caseAnalysis);
    return new SavedReview(saveReview(response), response);
  }

  /** RAG 테스트 API 응답을 위한 반환 타입이다. */
  @Value
  public static class SavedReview {
    Long id;
    PolicyRagResponse review;
  }
}
