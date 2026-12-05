package com.teamrefund.gre.service.orchestrator.run;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.openai.errors.OpenAIIoException;
import com.openai.errors.OpenAIServiceException;
import com.teamrefund.gre.exception.AgentException;
import com.teamrefund.gre.exception.OrchestratorFailure;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataAccessResourceFailureException;

class OrchestratorFailureTest {
  @ParameterizedTest
  @ValueSource(ints = {408, 409, 429, 500, 503})
  void permitsTransientApiFailures(int status) {
    var exception = mock(OpenAIServiceException.class);
    when(exception.statusCode()).thenReturn(status);
    assertThat(OrchestratorFailure.classify(exception, "GENERAL")).isEqualTo("AI_REQUEST_FAILED");
  }

  @ParameterizedTest
  @ValueSource(ints = {400, 401, 403, 404, 422})
  void rejectsPermanentApiFailures(int status) {
    var exception = mock(OpenAIServiceException.class);
    when(exception.statusCode()).thenReturn(status);
    assertThat(OrchestratorFailure.classify(exception, "GENERAL")).isEqualTo("GENERAL");
  }

  @Test
  void distinguishesNetworkAndResponseErrorsFromDatabaseAndUnknownErrors() {
    assertThat(
            OrchestratorFailure.classify(
                new RuntimeException(new OpenAIIoException("timeout")), "GENERAL"))
        .isEqualTo("AI_REQUEST_FAILED");
    assertThat(
            OrchestratorFailure.classify(
                AgentException.invalidResponse("invalid question"), "GENERAL"))
        .isEqualTo("AI_RESPONSE_INVALID");
    assertThat(
            OrchestratorFailure.classify(
                new DataAccessResourceFailureException("db down"), "GENERAL"))
        .isEqualTo("GENERAL");
    assertThat(OrchestratorFailure.classify(new IllegalStateException("bug"), "GENERAL"))
        .isEqualTo("GENERAL");
    assertThat(OrchestratorFailure.isRetryable(null)).isFalse();
  }
}
