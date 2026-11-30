package com.teamrefund.gre.entity.policy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class PolicyReviewResultTest {
  @Test
  void readsExistingResultsAndOmitsTestFieldsWhenWritten() {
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
            PolicyReviewResult.class);

    var review = result.getReviews().getFirst();
    assertEquals("chunk-1", review.getChunkId());
    assertEquals("return request status", review.getMissingInformation());

    var json = mapper.readTree(mapper.writeValueAsString(result));
    assertFalse(json.has("searchStatus"));
    assertFalse(json.has("searchNote"));
    assertFalse(json.path("reviews").get(0).has("applicability"));
    assertFalse(json.path("reviews").get(0).has("reason"));
    assertEquals("return deadline", json.path("evidenceGaps").asString());
  }
}
