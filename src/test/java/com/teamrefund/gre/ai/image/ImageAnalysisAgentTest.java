package com.teamrefund.gre.ai.image;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.prompt.Prompt;

class ImageAnalysisAgentTest {
  @Test
  void sendsOriginalImageAndPromptRulesAndReturnsDescription() throws Exception {
    ChatClient.Builder builder = mock(ChatClient.Builder.class);
    ChatClient client = mock(ChatClient.class);
    ChatClient.ChatClientRequestSpec request = mock(ChatClient.ChatClientRequestSpec.class);
    ChatClient.CallResponseSpec call = mock(ChatClient.CallResponseSpec.class);
    when(builder.build()).thenReturn(client);
    when(client.prompt(any(Prompt.class))).thenReturn(request);
    when(request.call()).thenReturn(call);
    when(call.content()).thenReturn("배송 중 파손된 상품의 사진입니다.");
    byte[] bytes = {0, 1, 2, (byte) 255};

    ImageAnalysisAgent agent = new ImageAnalysisAgent(builder);
    assertEquals("배송 중 파손된 상품의 사진입니다.", agent.analyze(bytes, "image/png"));

    ArgumentCaptor<Prompt> captor = ArgumentCaptor.forClass(Prompt.class);
    verify(client).prompt(captor.capture());
    Prompt prompt = captor.getValue();
    assertTrue(prompt.getSystemMessage().getText().contains("사진에 없는 정보는 추측하거나 만들어내지"));
    var media = prompt.getUserMessage().getMedia().getFirst();
    assertEquals("image/png", media.getMimeType().toString());
    assertArrayEquals(bytes, media.getDataAsByteArray());

    // 요청한 확인 항목이 시스템 규칙을 바꾸지 않고 사용자 메시지에 전달되는지 확인
    agent.analyze(bytes, "image/png", "주문번호를 확인해 주세요.");
    verify(client, times(2)).prompt(captor.capture());
    Prompt focusedPrompt = captor.getValue();
    assertTrue(focusedPrompt.getUserMessage().getText().contains("주문번호를 확인해 주세요."));
    assertEquals(prompt.getSystemMessage().getText(), focusedPrompt.getSystemMessage().getText());
  }
}
