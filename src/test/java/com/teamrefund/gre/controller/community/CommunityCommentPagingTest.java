package com.teamrefund.gre.controller.community;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.teamrefund.gre.entity.community.CommunityComment;
import com.teamrefund.gre.service.community.CommunityService;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class CommunityCommentPagingTest {
  @ParameterizedTest
  @ValueSource(strings = {"free", "questions", "disputes"})
  void returnsRequestedPageAndDefaultsToFirstPage(String boardType) throws Exception {
    var service = mock(CommunityService.class);
    var mvc = MockMvcBuilders.standaloneSetup(new CommunityController(service)).build();
    when(service.pagingCommentTotalRows(boardType, 1)).thenReturn(21L);
    var comment = new CommunityComment();
    comment.setId(11L);
    comment.setUserId(2L);
    comment.setContent("Second page comment");
    when(service.listComments(boardType, 1, 10, 10)).thenReturn(List.of(comment));
    when(service.listComments(boardType, 1, 10, 0)).thenReturn(List.of());

    mvc.perform(get("/api/community/" + boardType + "/posts/1/comments").param("pageNo", "2"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data[0].commentId").value(11))
        .andExpect(jsonPath("$.data[0].content").value("Second page comment"))
        .andExpect(jsonPath("$.pager.pageNo").value(2))
        .andExpect(jsonPath("$.pager.totalRows").value(21))
        .andExpect(jsonPath("$.pager.totalPageNo").value(3));
    verify(service).listComments(boardType, 1, 10, 10);

    mvc.perform(get("/api/community/" + boardType + "/posts/1/comments"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data").isEmpty())
        .andExpect(jsonPath("$.pager.pageNo").value(1));
    verify(service).listComments(boardType, 1, 10, 0);
    verify(service, never()).increaseViewCount(anyString(), anyLong());
  }
}
