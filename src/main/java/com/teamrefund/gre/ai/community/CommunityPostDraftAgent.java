package com.teamrefund.gre.ai.community;

import com.teamrefund.gre.config.AiMetricsConfig;
import com.teamrefund.gre.dto.query.community.PostDraftSourceResult;
import com.teamrefund.gre.dto.query.community.PostPolishResult;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/** 사건 자료를 바탕으로 커뮤니티 게시글 본문 초안을 생성하고 수정합니다. */
@Component
public class CommunityPostDraftAgent {
  private static final ZoneId CASE_HISTORY_ZONE = ZoneId.of("Asia/Seoul");

  private final ChatClient chatClient;
  private final ObservationRegistry observations;
  private final String draftPrompt;
  private final String polishPrompt;

  public CommunityPostDraftAgent(
      ChatClient.Builder chatClientBuilder, ObservationRegistry observations) throws IOException {
    this.chatClient = chatClientBuilder.build();
    this.observations = observations;
    // Agent가 생성될 때 게시판별 작성 규칙이 담긴 파일을 한 번 읽어 둠
    this.draftPrompt =
        new ClassPathResource("prompts/community-post-draft.txt")
            .getContentAsString(StandardCharsets.UTF_8);
    // 기존 초안에 사용자 요청을 반영하는 수정 규칙도 한 번 읽어 둠
    this.polishPrompt =
        new ClassPathResource("prompts/community-post-polish.txt")
            .getContentAsString(StandardCharsets.UTF_8);
  }

  // 게시판별 작성 규칙과 사건 자료로 최초 초안을 생성
  public String generate(String boardType, PostDraftSourceResult source) {
    return observe("draft")
        .observe(() -> call(draftPrompt, formatCaseInformation(boardType, source)));
  }

  // 사건 자료와 기존 초안을 참고해 사용자의 수정 요청을 반영
  public String revise(
      String boardType, PostDraftSourceResult source, String currentContent, String instructions) {
    // 사건 자료, 현재 초안, 수정 요청을 하나의 사용자 메시지로 구성
    String revisionRequest =
        """
        %s
        현재 초안:
        %s

        사용자 수정 요청:
        %s
        """
            .formatted(formatCaseInformation(boardType, source), currentContent, instructions);
    // 다듬기와 수정에 공통으로 적용하는 작성 규칙을 전달
    // 사건 기반 수정 API는 기존처럼 수정된 본문만 사용
    return observe("revise").observe(() -> callPolish(revisionRequest).getContent());
  }

  // 사용자가 입력한 글을 다듬고, 수정된 본문과 채팅용 처리 설명을 함께 반환
  public PostPolishResult polish(String boardType, String currentContent, String instructions) {
    String polishRequest =
        """
        게시판 종류(boardType): %s
        메모 또는 본문:
        %s
        """
            .formatted(boardType, currentContent);
    // 처음 다듬을 때는 본문만 전달하고, 후속 요청이면 수정 지시도 함께 전달
    if (instructions != null && !instructions.isBlank()) {
      polishRequest += "\n사용자 수정 요청:\n" + instructions;
    }
    var request = polishRequest;
    return observe("polish").observe(() -> callPolish(request));
  }

  private Observation observe(String operation) {
    return Observation.createNotStarted(AiMetricsConfig.COMMUNITY_AI, observations)
        .lowCardinalityKeyValue("operation", operation);
  }

  // 본문과 처리 설명을 각각 받을 수 있도록 AI 응답을 객체로 변환
  private PostPolishResult callPolish(String request) {
    Prompt prompt =
        Prompt.builder()
            .messages(new SystemMessage(polishPrompt), new UserMessage(request))
            .build();
    // AI의 구조화된 응답을 content와 summary 필드가 있는 객체로 변환
    return chatClient.prompt(prompt).call().entity(PostPolishResult.class);
  }

  private String formatCaseInformation(String boardType, PostDraftSourceResult source) {
    StringBuilder history = new StringBuilder();
    for (var entry : source.getHistories()) {
      if (entry.getDescription() == null || entry.getDescription().isBlank()) {
        continue;
      }
      var date = entry.getCreatedAt().atZone(CASE_HISTORY_ZONE).toLocalDate();
      history.append(
          "- %s | %s | %s%n"
              .formatted(date, entry.getCaseTimelineStatus(), entry.getDescription().strip()));
    }
    // 서비스에서 받은 사건 자료와 게시판 종류를 AI에 전달할 문장으로 구성
    return """
        게시판 종류(boardType): %s
        현재 사건 상태: %s
        사건 요약:
        %s

        사건 진행 이력(오래된 순):
        %s
        """
        .formatted(
            boardType,
            source.getCaseStatus(),
            source.getCaseSummary(),
            history.isEmpty() ? "없음" : history);
  }

  private String call(String systemPrompt, String caseInformation) {
    // 시스템 메시지에는 작성 규칙을, 사용자 메시지에는 사건 자료와 수정에 필요한 내용을 담음
    Prompt prompt =
        Prompt.builder()
            .messages(new SystemMessage(systemPrompt), new UserMessage(caseInformation))
            .build();
    // AI 응답을 기다린 뒤 생성된 본문만 문자열로 반환
    return chatClient.prompt(prompt).call().content();
  }
}
