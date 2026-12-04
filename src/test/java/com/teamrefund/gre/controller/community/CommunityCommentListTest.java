package com.teamrefund.gre.controller.community;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.teamrefund.gre.entity.community.CommunityComment;
import com.teamrefund.gre.entity.community.DisputePost;
import com.teamrefund.gre.entity.community.FreePost;
import com.teamrefund.gre.entity.community.QuestionPost;
import com.teamrefund.gre.service.community.CommunityPostDraftService;
import com.teamrefund.gre.service.community.CommunityService;
import java.util.stream.IntStream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class CommunityCommentListTest {
  @ParameterizedTest
  @ValueSource(strings = {"free", "questions", "disputes"})
  void returnsAllCommentsWithoutPagination(String boardType) throws Exception {
    var service = mock(CommunityService.class);
    var mvc =
        MockMvcBuilders.standaloneSetup(
                new CommunityController(service, mock(CommunityPostDraftService.class)))
            .build();
    var comments =
        IntStream.rangeClosed(1, 21)
            .mapToObj(
                number -> {
                  var comment = new CommunityComment();
                  comment.setId((long) number);
                  comment.setUserId(2L);
                  comment.setContent("Comment " + number);
                  return comment;
                })
            .toList();
    if (boardType.equals("free")) when(service.getFreePost(1)).thenReturn(new FreePost());
    if (boardType.equals("questions"))
      when(service.getQuestionPost(1)).thenReturn(new QuestionPost());
    if (boardType.equals("disputes")) when(service.getDisputePost(1)).thenReturn(new DisputePost());
    when(service.listComments(boardType, 1)).thenReturn(comments);
    mvc.perform(get("/api/community/" + boardType + "/posts/1/comments"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.length()").value(21))
        .andExpect(jsonPath("$[20].commentId").value(21))
        .andExpect(jsonPath("$[20].content").value("Comment 21"));
    verify(service).listComments(boardType, 1);
    verify(service, never()).increaseViewCount(anyString(), anyLong());
  }
}
