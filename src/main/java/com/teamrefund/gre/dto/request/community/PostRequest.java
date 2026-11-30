package com.teamrefund.gre.dto.request.community;

import lombok.Data;

/** 커뮤니티 게시글 작성과 수정에 필요한 내용을 받습니다. */
@Data
public class PostRequest {
  private String title;

  private String content;

  private String questionCategory;

  private String merchantName;

  private String purchaseSite;

  private String disputeType;

  private String resolutionStatus;
}
