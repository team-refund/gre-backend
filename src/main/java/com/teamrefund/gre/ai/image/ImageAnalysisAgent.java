package com.teamrefund.gre.ai.image;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.content.Media;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.springframework.util.MimeType;

/** 증빙 사진을 분석해 설명을 반환합니다. DB 조회와 저장은 Service에서 처리합니다. */
@Component
public class ImageAnalysisAgent {
  private final ChatClient chatClient;
  private final String analysisPrompt;

  public ImageAnalysisAgent(ChatClient.Builder chatClientBuilder) throws IOException {
    this.chatClient = chatClientBuilder.build();
    this.analysisPrompt =
        new ClassPathResource("prompts/image-analysis.txt")
            .getContentAsString(StandardCharsets.UTF_8);
  }

  public String analyze(byte[] imageData, String contentType) {
    // 분석 역할과 작성 규칙은 프롬프트 파일에서 읽어 시스템 메시지에 설정
    SystemMessage systemMessage = SystemMessage.builder().text(analysisPrompt).build();

    // DB에서 읽은 사진 바이트와 MIME 타입으로 이미지 미디어 생성
    Media media =
        Media.builder()
            .mimeType(MimeType.valueOf(contentType))
            .data(new ByteArrayResource(imageData))
            .build();

    // 추가 확인 요청 없이 사진 자체를 설명하도록 요청
    String question = "첨부된 증빙 사진을 분석하고 사진 설명을 작성하세요.";
    UserMessage userMessage = UserMessage.builder().text(question).media(media).build();

    Prompt prompt = Prompt.builder().messages(systemMessage, userMessage).build();

    // 전체 설명을 받은 뒤 Service에 반환
    return chatClient.prompt(prompt).call().content();
  }
}
