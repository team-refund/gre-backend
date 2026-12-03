package com.teamrefund.gre.ai.community;

import com.teamrefund.gre.dto.query.community.PostDraftSourceResult;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/** 사건 자료를 바탕으로 커뮤니티 게시글 본문 초안을 생성하고 수정합니다. */
@Component
public class CommunityPostDraftAgent {
  private final ChatClient chatClient;
  private final String draftPrompt;
  private final String revisionPrompt;

  public CommunityPostDraftAgent(ChatClient.Builder chatClientBuilder) throws IOException {
    this.chatClient = chatClientBuilder.build();
    // Agent가 생성될 때 게시판별 작성 규칙이 담긴 파일을 한 번 읽어 둠
    this.draftPrompt =
        new ClassPathResource("prompts/community-post-draft.txt")
            .getContentAsString(StandardCharsets.UTF_8);
    // 기존 초안에 사용자 요청을 반영하는 수정 규칙도 한 번 읽어 둠
    this.revisionPrompt =
        new ClassPathResource("prompts/community-post-revise.txt")
            .getContentAsString(StandardCharsets.UTF_8);
  }

  // 게시판별 작성 규칙과 사건 자료로 최초 초안을 생성
  public String generate(String boardType, PostDraftSourceResult source) {
    return call(draftPrompt, formatCaseInformation(boardType, source));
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
    // 수정할 때도 게시판별 작성 규칙을 적용하고 수정 규칙을 함께 전달
    return call(draftPrompt + "\n\n" + revisionPrompt, revisionRequest);
  }

  private String formatCaseInformation(String boardType, PostDraftSourceResult source) {
    // 서비스에서 받은 사건 자료와 게시판 종류를 AI에 전달할 문장으로 구성
    return """
        게시판 종류(boardType): %s
        현재 사건 상태: %s
        사건 요약:
        %s
        """
        .formatted(boardType, source.getCaseStatus(), source.getCaseSummary());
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
