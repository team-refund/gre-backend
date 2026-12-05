package com.teamrefund.gre.service.community;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.teamrefund.gre.controller.community.CommunityController;
import com.teamrefund.gre.dao.community.*;
import com.teamrefund.gre.dto.request.community.CommentRequest;
import com.teamrefund.gre.entity.community.CommunityComment;
import com.teamrefund.gre.entity.community.FreePost;
import com.teamrefund.gre.entity.community.QuestionPost;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.exception.ErrorCode;
import com.teamrefund.gre.service.auth.ActiveUserService;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.Authentication;

class CommunityServiceTest {
  private final FreePostDao free = mock(FreePostDao.class);
  private final QuestionPostDao questions = mock(QuestionPostDao.class);
  private final DisputePostDao disputes = mock(DisputePostDao.class);
  private final CommunityCommentDao comments = mock(CommunityCommentDao.class);
  private final CommunityPostLikeDao likes = mock(CommunityPostLikeDao.class);
  private final ActiveUserService users = mock(ActiveUserService.class);
  private final CommunityService service =
      new CommunityService(free, questions, disputes, comments, likes, users);
  private final CommunityController controller =
      new CommunityController(service, mock(CommunityPostDraftService.class));

  private Authentication user(long userId) {
    var auth = mock(Authentication.class);
    when(auth.getName()).thenReturn("user");
    when(users.requireActiveUserId("user")).thenReturn(userId);
    return auth;
  }

  private CommentRequest edit() {
    var request = new CommentRequest();
    request.setContent("changed");
    return request;
  }

  @Test
  void missingPostsAndCommentsAreNotFound() {
    assertCode(ErrorCode.COMMUNITY_POST_NOT_FOUND, () -> controller.getPost("free", 1L));
    assertCode(ErrorCode.COMMUNITY_POST_NOT_FOUND, () -> controller.getPost("questions", 1L));
    assertCode(ErrorCode.COMMUNITY_POST_NOT_FOUND, () -> controller.getPost("disputes", 1L));
    assertCode(ErrorCode.COMMUNITY_COMMENT_NOT_FOUND, () -> controller.deleteComment(1L, user(2)));
  }

  @Test
  void anotherAuthorCannotDeletePostAndItsComments() {
    FreePost post = new FreePost();
    post.setUserId(2L);
    when(free.findById(1L)).thenReturn(post);
    assertCode(ErrorCode.FORBIDDEN, () -> controller.deletePost("free", 1L, user(3)));
    verifyNoInteractions(comments);
    verify(free, never()).deletePost(anyLong(), anyLong());
  }

  @Test
  void acceptedCommentCannotBeDeletedByItsAuthor() {
    CommunityComment comment = new CommunityComment();
    comment.setUserId(2L);
    comment.setQuestionPostId(10L);
    when(comments.findById(5L)).thenReturn(comment);
    QuestionPost post = new QuestionPost();
    post.setCheckedCommentId(5);
    when(questions.findById(10L)).thenReturn(post);
    assertCode(
        ErrorCode.COMMUNITY_ACCEPTED_COMMENT_DELETE_FORBIDDEN,
        () -> controller.deleteComment(5L, user(2)));
    verify(comments, never()).deleteComment(anyLong(), anyLong());
    verify(comments, never()).clearAcceptedComment(anyLong());
  }

  @Test
  void acceptedCommentCannotBeUpdatedByItsAuthor() {
    CommunityComment comment = new CommunityComment();
    comment.setUserId(2L);
    comment.setQuestionPostId(10L);
    when(comments.findById(5L)).thenReturn(comment);
    QuestionPost post = new QuestionPost();
    post.setCheckedCommentId(5);
    when(questions.findById(10L)).thenReturn(post);
    assertCode(
        ErrorCode.COMMUNITY_ACCEPTED_COMMENT_UPDATE_FORBIDDEN,
        () -> controller.updateComment(5L, edit(), user(2)));
    verify(comments, never()).updateComment(anyLong(), anyLong(), anyString());
  }

  @Test
  void commentCanBeUpdatedAfterAcceptanceIsCleared() {
    CommunityComment comment = new CommunityComment();
    comment.setUserId(2L);
    comment.setQuestionPostId(10L);
    when(comments.findById(5L)).thenReturn(comment);
    when(questions.findById(10L)).thenReturn(new QuestionPost());
    when(comments.updateComment(5, 2, "changed")).thenReturn(1);
    controller.updateComment(5L, edit(), user(2));
    verify(comments).updateComment(5, 2, "changed");
  }

  @Test
  void commentCanBeDeletedAfterAcceptanceIsCleared() {
    CommunityComment comment = new CommunityComment();
    comment.setUserId(2L);
    comment.setQuestionPostId(10L);
    when(comments.findById(5L)).thenReturn(comment);
    when(questions.findById(10L)).thenReturn(new QuestionPost());
    when(comments.deleteComment(5, 2)).thenReturn(1);
    controller.deleteComment(5L, user(2));
    verify(comments).deleteComment(5, 2);
    verify(comments, never()).clearAcceptedComment(anyLong());
  }

  @Test
  void failedWriteIsConflict() {
    FreePost post = new FreePost();
    post.setTitle("title");
    post.setContent("content");
    assertCode(ErrorCode.COMMUNITY_WRITE_CONFLICT, () -> service.createFreePost(post));
  }

  @Test
  void invalidAcceptedCommentDoesNotChangeQuestionStatus() {
    QuestionPost post = new QuestionPost();
    post.setUserId(2L);
    when(questions.findById(1L)).thenReturn(post);
    assertCode(ErrorCode.INVALID_REQUEST, () -> service.updateQuestionStatus(1, "RESOLVED", 99));
    verify(questions, never()).updateQuestionPostQEustionStatus(anyLong(), anyString());
  }

  private void assertCode(ErrorCode expected, Runnable action) {
    assertEquals(expected, assertThrows(BusinessException.class, action::run).getErrorCode());
  }
}
