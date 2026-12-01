package com.teamrefund.gre.controller.email;

import com.teamrefund.gre.ai.EmailDraftAgent;
import com.teamrefund.gre.ai.email.EmailDraftRequest;
import com.teamrefund.gre.ai.email.EmailDraftResult;
import com.teamrefund.gre.ai.orchestrator.OrchestratorState;
import com.teamrefund.gre.exception.BusinessException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ClassPathResource;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;
import tools.jackson.databind.json.JsonMapper;

@Profile("email-draft-preview")
@RestController
@RequiredArgsConstructor
public class EmailDraftPreviewController {
  private final EmailDraftAgent agent;
  private final JsonMapper jsonMapper;

  @PostMapping(value = "/api/email-drafts/preview", produces = "application/x-ndjson")
  public StreamingResponseBody generateOrRevise(
      @Valid @RequestBody(required = false) RevisionRequest revision) throws IOException {
    var request = loadPreviewRequest();
    return output -> {
      EmailDraftResult result;
      try {
        Consumer<String> onChunk =
            chunk -> writeEvent(output, Map.of("type", "delta", "text", chunk));
        result =
            revision == null
                ? agent.generate(request, onChunk)
                : agent.revise(
                    request,
                    revision.currentSubject(),
                    revision.currentBody(),
                    revision.instructions(),
                    onChunk);
      } catch (BusinessException failure) {
        if (failure.getCause() instanceof UncheckedIOException disconnected) {
          throw disconnected.getCause();
        }
        writeEvent(output, Map.of("type", "error", "message", failure.getMessage()));
        return;
      }
      writeEvent(output, Map.of("type", "completed", "draft", result));
    };
  }

  private void writeEvent(OutputStream output, Map<String, ?> event) {
    try {
      output.write(jsonMapper.writeValueAsBytes(event));
      output.write('\n');
      output.flush();
    } catch (IOException failure) {
      throw new UncheckedIOException(failure);
    }
  }

  private EmailDraftRequest loadPreviewRequest() throws IOException {
    var resource = new ClassPathResource("preview/email-draft-state.json");
    try (var input = resource.getInputStream()) {
      var state = jsonMapper.readValue(input, OrchestratorState.class);
      return agent.createEmailDraftRequest(
          state, "email-draft", null, "REFUND_REQUEST", "support@example.com", "en", List.of());
    }
  }

  public record RevisionRequest(
      @NotBlank @Size(max = 255) String currentSubject,
      @NotBlank @Size(max = 20000) String currentBody,
      @NotBlank @Size(max = 2000) String instructions) {}
}
