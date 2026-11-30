package com.teamrefund.gre.dto.request.community;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/** 커뮤니티 게시글 작성과 수정에 필요한 내용을 받습니다. */
@Data
public class PostRequest {
  @NotBlank
  @Size(max = 255)
  private String title;

  @NotBlank private String content;

  @Size(max = 50)
  private String questionCategory;

  @Size(max = 255)
  private String merchantName;

  @Size(max = 500)
  private String purchaseSite;

  @Size(max = 50)
  private String disputeType;

  @Size(max = 30)
  private String resolutionStatus;
}
