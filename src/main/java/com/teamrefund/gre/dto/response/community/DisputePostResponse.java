package com.teamrefund.gre.dto.response.community;

import java.time.Instant;
import lombok.Data;

/** 피해사례공유 게시판 상세 화면에 표시할 게시글 정보입니다. */
@Data
public class DisputePostResponse {
  private Long postId;
  private String boardType;
  private String title;
  private String content;
  private Long authorId;
  private Integer viewCount;
  private Instant createdAt;
  private Instant updatedAt;
  private String merchantName;
  private String purchaseSite;
  private String disputeType;
  private String resolutionStatus;
}
