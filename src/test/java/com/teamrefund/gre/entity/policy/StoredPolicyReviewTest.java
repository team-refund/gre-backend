package com.teamrefund.gre.entity.policy;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class StoredPolicyReviewTest {
  @Test
  void preservesFullReviewWhenWritten() {
    var mapper = JsonMapper.builder().build();
    var result =
        mapper.readValue(
            """
            {
              "searchStatus": "EVIDENCE_SUFFICIENT",
              "searchNote": "test summary",
              "clauses": [],
              "reviews": [{
                "chunkId": "chunk-1",
                "applicability": "UNCERTAIN",
                "reason": "test rationale",
                "missingInformation": "return request status"
              }],
              "evidenceGaps": "return deadline"
            }
            """,
            StoredPolicyReview.class);

    var review = result.getReviews().getFirst();
    assertEquals("chunk-1", review.getChunkId());
    assertEquals("return request status", review.getMissingInformation());

    var json = mapper.readTree(mapper.writeValueAsString(result));
    assertEquals("EVIDENCE_SUFFICIENT", json.path("searchStatus").asString());
    assertEquals("test summary", json.path("searchNote").asString());
    assertEquals("UNCERTAIN", json.path("reviews").get(0).path("applicability").asString());
    assertEquals("test rationale", json.path("reviews").get(0).path("reason").asString());
    assertEquals("return deadline", json.path("evidenceGaps").asString());
  }
}
