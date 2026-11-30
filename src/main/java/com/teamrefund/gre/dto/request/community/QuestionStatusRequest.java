package com.teamrefund.gre.dto.request.community;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/** 질문의 상태와 채택할 댓글 정보를 받습니다. */
@Data
public class QuestionStatusRequest {
  @NotBlank
  @Size(max = 20)
  private String questionStatus;

  private Integer checkedCommentId;
}
