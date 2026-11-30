package com.teamrefund.gre.dto.request.community;

import lombok.Data;

/** 질문의 상태와 채택할 댓글 정보를 받습니다. */
@Data
public class QuestionStatusRequest {
  private String questionStatus;

  private Integer checkedCommentId;
}
