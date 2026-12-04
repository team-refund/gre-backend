package com.teamrefund.gre.controller.community;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.teamrefund.gre.entity.community.DisputePost;
import com.teamrefund.gre.entity.community.FreePost;
import com.teamrefund.gre.entity.community.QuestionPost;
import com.teamrefund.gre.service.community.CommunityPostDraftService;
import com.teamrefund.gre.service.community.CommunityService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class CommunityViewCountTest {
  private final CommunityService service = mock(CommunityService.class);
  private final Authentication user = mock(Authentication.class);
  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    mvc =
        MockMvcBuilders.standaloneSetup(
                new CommunityController(service, mock(CommunityPostDraftService.class)))
            .build();
    when(user.getName()).thenReturn("user");
    when(service.getUserId("user")).thenReturn(2L);
    var free = new FreePost();
    free.setId(1L);
    free.setUserId(2L);
    free.setViewCount(7);
    when(service.getFreePost(1)).thenReturn(free);
    when(service.createFreePost(any())).thenReturn(1L);
    var question = new QuestionPost();
    question.setId(1L);
    question.setUserId(2L);
    question.setViewCount(7);
    when(service.getQuestionPost(1)).thenReturn(question);
    when(service.createQuestionPost(any())).thenReturn(1L);
    var dispute = new DisputePost();
    dispute.setId(1L);
    dispute.setUserId(2L);
    dispute.setViewCount(7);
    when(service.getDisputePost(1)).thenReturn(dispute);
    when(service.createDisputePost(any())).thenReturn(1L);
  }

  @ParameterizedTest
  @ValueSource(strings = {"free", "questions", "disputes"})
  void detailGetIncreasesOnceAndReturnsIncreasedCount(String board) throws Exception {
    mvc.perform(get("/api/community/{board}/posts/1", board))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.viewCount").value(8));
    verify(service).increaseViewCount(board, 1);
  }

  @ParameterizedTest
  @ValueSource(strings = {"free", "questions", "disputes"})
  void createAndUpdateResponsesDoNotIncreaseViews(String board) throws Exception {
    mvc.perform(
            post("/api/community/{board}/posts", board)
                .principal(user)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"title\":\"title\",\"content\":\"content\"}"))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.viewCount").value(7));
    mvc.perform(
            put("/api/community/{board}/posts/1", board)
                .principal(user)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"title\":\"title\",\"content\":\"content\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.viewCount").value(7));
    verify(service, never()).increaseViewCount(anyString(), anyLong());
  }

  @Test
  void acceptingAnswerDoesNotIncreaseViews() throws Exception {
    mvc.perform(
            put("/api/community/questions/posts/1/status")
                .principal(user)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"questionStatus\":\"RESOLVED\",\"checkedCommentId\":3}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.viewCount").value(7));
    verify(service, never()).increaseViewCount(anyString(), anyLong());
  }
}
