package com.teamrefund.gre.dto.response.community;

import java.time.Instant;
import lombok.Data;

/** 질문게시판 상세 화면에 표시할 게시글 정보입니다. */
@Data
public class QuestionPostResponse {
  private Long postId;
  private String boardType;
  private String title;
  private String content;
  private Long authorId;
  private Integer viewCount;
  private Instant createdAt;
  private Instant updatedAt;
  private String questionCategory;
  private String questionStatus;
  private Integer checkedCommentId;
  private Instant resolvedAt;
}
