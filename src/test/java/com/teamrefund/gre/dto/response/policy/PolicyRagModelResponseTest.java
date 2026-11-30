package com.teamrefund.gre.dto.response.policy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class PolicyRagModelResponseTest {
  @Test
  void readsUnknownTestValuesWithoutLosingReviewData() {
    var mapper = JsonMapper.builder().build();
    var response =
        mapper.readValue(
            """
            {
              "searchStatus": "UNKNOWN",
              "reviews": [
                {"chunkId": "chunk-1", "applicability": "UNKNOWN", "missingInformation": "deadline"},
                {"chunkId": "chunk-2", "applicability": "UNCERTAIN"}
              ],
              "evidenceGaps": "return request status"
            }
            """,
            PolicyRagModelResponse.class);

    assertNull(response.getSearchStatus());
    var firstReview = response.getReviews().getFirst();
    assertNull(firstReview.getApplicability());
    assertEquals("chunk-1", firstReview.getChunkId());
    assertEquals("deadline", firstReview.getMissingInformation());
    assertEquals(
        PolicyRagResponse.Applicability.UNCERTAIN, response.getReviews().get(1).getApplicability());
    assertEquals("return request status", response.getEvidenceGaps());
  }
}
