package com.teamrefund.gre.tool;

import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.exception.ErrorCode;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.document.Document;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

@Component
@Slf4j
public class PolicySearchTool {
  public static final String CHUNKS = "policyChunks";
  public static final String QUERIES = "policyQueries";
  public static final String SEARCH_COMPLETED = "policySearchCompleted";

  private final VectorStore vectorStore;
  private final double similarityThreshold;
  private final int topK;

  public PolicySearchTool(
      VectorStore vectorStore,
      @Value("${gre.policy.search.similarity-threshold}") double similarityThreshold,
      @Value("${gre.policy.search.top-k}") int topK) {
    this.vectorStore = vectorStore;
    this.similarityThreshold = similarityThreshold;
    this.topK = topK;
  }

  @Tool(description = "공식 정책을 한 번 벡터 검색합니다. 핵심 정책 쟁점을 담은 검색어를 입력하세요.")
  @SuppressWarnings("unchecked")
  public List<Map<String, Object>> searchPolicy(String query, ToolContext context) {
    if (!StringUtils.hasText(query)) {
      throw new BusinessException(ErrorCode.POLICY_SEARCH_FAILED);
    }
    List<String> queries = (List<String>) context.getContext().get(QUERIES);
    if (!queries.isEmpty()) {
      log.warn("추가 정책 벡터 검색 요청을 건너뜁니다");
      return List.of();
    }
    queries.add(query);
    log.info("정책 벡터 검색 시작. attempt={}", queries.size());

    SearchRequest searchRequest =
        SearchRequest.builder()
            .query(query)
            .filterExpression(new FilterExpressionBuilder().eq("platform", "EBAY").build())
            .similarityThreshold(similarityThreshold)
            .topK(topK)
            .build();
    List<Document> chunks = vectorStore.similaritySearch(searchRequest);
    List<Document> accumulatedChunks = (List<Document>) context.getContext().get(CHUNKS);
    int previousChunkCount = accumulatedChunks.size();
    Set<String> accumulatedChunkIds = new HashSet<>();
    for (Document accumulatedChunk : accumulatedChunks) {
      accumulatedChunkIds.add(accumulatedChunk.getId());
    }
    for (Document chunk : chunks) {
      boolean isNewChunk = accumulatedChunkIds.add(chunk.getId());
      if (isNewChunk) {
        accumulatedChunks.add(chunk);
      }
    }
    log.info(
        "정책 벡터 검색 완료. attempt={}, matchedCount={}, newCount={}, uniqueCount={}",
        queries.size(),
        chunks.size(),
        accumulatedChunks.size() - previousChunkCount,
        accumulatedChunks.size());
    var toolResults =
        accumulatedChunks.subList(previousChunkCount, accumulatedChunks.size()).stream()
            .map(
                chunk ->
                    Map.<String, Object>of(
                        "chunkId", chunk.getId(),
                        "text", chunk.getText(),
                        "metadata", chunk.getMetadata()))
            .toList();
    ((AtomicBoolean) context.getContext().get(SEARCH_COMPLETED)).set(true);
    return toolResults;
  }
}
