package com.teamrefund.gre.ai;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.teamrefund.gre.dao.policy.PolicyRagResultDao;
import com.teamrefund.gre.dto.response.policy.PolicyRagResponse.SearchStatus;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.tool.PolicySearchState;
import com.teamrefund.gre.tool.PolicySearchTool;
import io.micrometer.observation.ObservationRegistry;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;

class PolicyReviewFlowTest {
  @Test
  void emptySearchBypassesMalformedModelJsonAndCanBeSaved() throws Exception {
    VectorStore vectorStore = mock(VectorStore.class);
    when(vectorStore.similaritySearch(any(SearchRequest.class))).thenReturn(List.of());
    PolicySearchTool searchTool =
        new PolicySearchTool(vectorStore, 0.0, 5, ObservationRegistry.NOOP);
    PolicyRagResultDao dao = mock(PolicyRagResultDao.class);
    when(dao.insert(any()))
        .thenAnswer(
            invocation -> {
              com.teamrefund.gre.entity.policy.PolicyRagResult result = invocation.getArgument(0);
              result.setId(15L);
              assertTrue(result.getReviewResult().getClauses().isEmpty());
              assertEquals(
                  SearchStatus.POLICY_NOT_FOUND, result.getReviewResult().getSearchStatus());
              return 1;
            });
    PolicyReviewAgent agent = createAgent(searchTool, dao, false);

    var review = agent.reviewPolicy("case analysis");
    assertEquals(15L, agent.saveReviewResult(review, 42L).getPolicyRagResultId());
    verify(vectorStore, times(1)).similaritySearch(any(SearchRequest.class));
    verify(dao, times(1)).insert(any());
  }

  @Test
  void failedSearchCannotBeSavedEvenIfModelContinues() throws Exception {
    VectorStore vectorStore = mock(VectorStore.class);
    when(vectorStore.similaritySearch(any(SearchRequest.class)))
        .thenThrow(new IllegalStateException("search failed"));
    PolicySearchTool searchTool =
        new PolicySearchTool(vectorStore, 0.0, 5, ObservationRegistry.NOOP);
    PolicyRagResultDao dao = mock(PolicyRagResultDao.class);
    PolicyReviewAgent agent = createAgent(searchTool, dao, true);

    assertThrows(
        BusinessException.class,
        () -> agent.saveReviewResult(agent.reviewPolicy("case analysis"), 42L));
    verifyNoInteractions(dao);
  }

  @Test
  void searchDeduplicatesChunksAndSkipsSecondVectorSearch() {
    VectorStore vectorStore = mock(VectorStore.class);
    Document chunk = new Document("policy text");
    when(vectorStore.similaritySearch(any(SearchRequest.class))).thenReturn(List.of(chunk, chunk));
    PolicySearchTool searchTool =
        new PolicySearchTool(vectorStore, 0.0, 5, ObservationRegistry.NOOP);
    List<Document> chunks = new ArrayList<>();
    PolicySearchState completed = new PolicySearchState();
    ToolContext context =
        new ToolContext(
            Map.of(
                PolicySearchTool.CHUNKS, chunks,
                PolicySearchTool.QUERIES, new ArrayList<String>(),
                PolicySearchTool.SEARCH_COMPLETED, completed));

    var result = searchTool.searchPolicy("refund deadline", context);

    assertTrue(completed.isCompleted());
    assertEquals(1, chunks.size());
    assertEquals(1, result.size());
    assertEquals("C1", result.getFirst().get("chunkId"));
    assertTrue(searchTool.searchPolicy("another query", context).isEmpty());
    verify(vectorStore, times(1)).similaritySearch(any(SearchRequest.class));
  }

  @Test
  void successfulReviewStoresAndReturnsTheSamePolicyInformation() throws Exception {
    VectorStore vectorStore = mock(VectorStore.class);
    Document chunk = new Document("policy text");
    chunk.getMetadata().put("policyTitle", "Return policy");
    chunk.getMetadata().put("sourceUrl", "https://www.ebay.com/help");
    when(vectorStore.similaritySearch(any(SearchRequest.class))).thenReturn(List.of(chunk));
    PolicySearchTool searchTool =
        new PolicySearchTool(vectorStore, 0.0, 5, ObservationRegistry.NOOP);
    PolicyRagResultDao dao = mock(PolicyRagResultDao.class);
    when(dao.insert(any()))
        .thenAnswer(
            invocation -> {
              com.teamrefund.gre.entity.policy.PolicyRagResult result = invocation.getArgument(0);
              assertEquals(42L, result.getReviewResult().getCaseId());
              assertEquals("review summary", result.getReviewResult().getSearchNote());
              assertEquals(
                  "review reason", result.getReviewResult().getReviews().getFirst().getReason());
              result.setId(16L);
              return 1;
            });
    String modelJson =
        """
        {
          "searchStatus": "EVIDENCE_SUFFICIENT",
          "searchNote": "review summary",
          "reviews": [{
            "chunkId": "%s",
            "applicability": "UNCERTAIN",
            "reason": "review reason",
            "missingInformation": "return deadline"
          }],
          "evidenceGaps": "return request"
        }
        """
            .formatted("C1");
    PolicyReviewAgent agent = createAgent(searchTool, dao, false, modelJson);

    var review = agent.reviewPolicy("case analysis");
    var result = agent.saveReviewResult(review, 42L);

    assertEquals(42L, result.getCaseId());
    assertEquals(16L, result.getPolicyRagResultId());
    assertEquals("review summary", result.getSearchNote());
    assertEquals(chunk.getId(), result.getClauses().getFirst().getChunkId());
    assertEquals("policy text", result.getClauses().getFirst().getOriginalTextEn());
    assertEquals("UNCERTAIN", result.getReviews().getFirst().getApplicability().name());
    assertEquals("review reason", result.getReviews().getFirst().getReason());
    assertEquals("return deadline", result.getReviews().getFirst().getMissingInformation());
    assertEquals("return request", result.getEvidenceGaps());
    verify(dao, times(1)).insert(any());
  }

  @Test
  void unknownChunkAliasCannotBeSaved() throws Exception {
    VectorStore vectorStore = mock(VectorStore.class);
    when(vectorStore.similaritySearch(any(SearchRequest.class)))
        .thenReturn(List.of(new Document("policy text")));
    PolicyRagResultDao dao = mock(PolicyRagResultDao.class);
    var agent =
        createAgent(
            new PolicySearchTool(vectorStore, 0.0, 5, ObservationRegistry.NOOP),
            dao,
            false,
            """
            {"searchStatus":"EVIDENCE_SUFFICIENT","reviews":[
              {"chunkId":"C2","applicability":"APPLICABLE","reason":"reason"}
            ]}
            """);

    assertThrows(
        BusinessException.class,
        () -> agent.saveReviewResult(agent.reviewPolicy("case analysis"), 42L));
    verifyNoInteractions(dao);
  }

  private PolicyReviewAgent createAgent(
      PolicySearchTool searchTool, PolicyRagResultDao dao, boolean swallowSearchFailure)
      throws Exception {
    return createAgent(searchTool, dao, swallowSearchFailure, "invalid model JSON");
  }

  private PolicyReviewAgent createAgent(
      PolicySearchTool searchTool,
      PolicyRagResultDao dao,
      boolean swallowSearchFailure,
      String modelJson)
      throws Exception {
    ChatClient.Builder builder = mock(ChatClient.Builder.class);
    when(builder.clone()).thenReturn(builder);
    when(builder.defaultOptions(any(org.springframework.ai.openai.OpenAiChatOptions.Builder.class)))
        .thenReturn(builder);
    ChatClient client = mock(ChatClient.class);
    ChatClient.ChatClientRequestSpec request =
        mock(ChatClient.ChatClientRequestSpec.class, RETURNS_SELF);
    ChatClient.CallResponseSpec call = mock(ChatClient.CallResponseSpec.class);
    when(builder.build()).thenReturn(client);
    when(client.prompt()).thenReturn(request);
    when(request.call()).thenReturn(call);
    doAnswer(
            invocation -> {
              Map<String, Object> context = invocation.getArgument(0);
              when(call.content())
                  .thenAnswer(
                      ignored -> {
                        try {
                          searchTool.searchPolicy("refund deadline", new ToolContext(context));
                        } catch (RuntimeException failure) {
                          if (!swallowSearchFailure) {
                            throw failure;
                          }
                        }
                        return modelJson;
                      });
              return request;
            })
        .when(request)
        .toolContext(anyMap());
    return new PolicyReviewAgent(builder, searchTool, dao);
  }
}
