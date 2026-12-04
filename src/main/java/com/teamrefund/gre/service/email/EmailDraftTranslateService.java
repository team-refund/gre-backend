package com.teamrefund.gre.service.email;

import com.teamrefund.gre.dto.request.email.EmailDraftTranslationRequest;
import com.teamrefund.gre.dto.response.email.EmailDraftTranslationResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

@Service
public class EmailDraftTranslateService {
  private final ChatClient chatClient;
  private final JsonMapper jsonMapper;
  private final String draftPrompt;

  public EmailDraftTranslateService(ChatClient.Builder chatClientBuilder, JsonMapper jsonMapper)
      throws IOException {
    this.chatClient = chatClientBuilder.build();
    this.jsonMapper = jsonMapper;
    this.draftPrompt =
        new ClassPathResource("prompts/email-draft-translate.md")
            .getContentAsString(StandardCharsets.UTF_8);
  }

  public EmailDraftTranslationResponse translateDraft(EmailDraftTranslationRequest request) {
    return chatClient
        .prompt()
        .system(draftPrompt)
        .user(jsonMapper.writeValueAsString(request))
        .call()
        .entity(EmailDraftTranslationResponse.class);
  }
}
