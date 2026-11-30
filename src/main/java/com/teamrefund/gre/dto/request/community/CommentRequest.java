package com.teamrefund.gre.dto.request.community;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/** 게시글에 작성할 댓글 내용을 받습니다. */
@Data
public class CommentRequest {
  @NotBlank private String content;
}
