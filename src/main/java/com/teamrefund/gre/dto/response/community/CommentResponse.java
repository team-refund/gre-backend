package com.teamrefund.gre.dto.response.community;

import java.time.Instant;
import lombok.Data;

/** 게시글 상세 화면에 표시할 댓글 정보입니다. */
@Data
public class CommentResponse {
  private Long commentId;
  private Long postId;
  private String boardType;
  private Long authorId;
  private String content;
  private Instant createdAt;
  private Instant updatedAt;
}
