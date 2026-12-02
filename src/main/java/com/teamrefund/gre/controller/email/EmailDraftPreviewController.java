package com.teamrefund.gre.controller.email;

import com.teamrefund.gre.ai.EmailDraftAgent;
import com.teamrefund.gre.ai.email.EmailDraftRequest;
import com.teamrefund.gre.ai.email.EmailDraftResult;
import com.teamrefund.gre.ai.orchestrator.OrchestratorState;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

@Profile("email-draft-preview")
@RestController
@RequiredArgsConstructor
public class EmailDraftPreviewController {
  private final EmailDraftAgent agent;
  private final JsonMapper jsonMapper;

  @PostMapping(value = "/api/email-drafts/preview", produces = MediaType.APPLICATION_NDJSON_VALUE)
  public byte[] generateOrRevise(@Valid @RequestBody(required = false) RevisionRequest revision)
      throws IOException {
    var request = loadPreviewRequest();
    EmailDraftResult draft =
        revision == null
            ? agent.run(request)
            : agent.revise(
                request,
                revision.currentSubject(),
                revision.currentBody(),
                revision.instructions());
    String completedEvent =
        jsonMapper
            .writer()
            .without(SerializationFeature.INDENT_OUTPUT)
            .writeValueAsString(Map.of("type", "completed", "draft", draft));
    return (completedEvent + "\n").getBytes(StandardCharsets.UTF_8);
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
