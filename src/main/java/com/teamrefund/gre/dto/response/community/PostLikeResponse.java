package com.teamrefund.gre.dto.response.community;

import lombok.Data;

/** 게시글의 좋아요 수와 로그인 사용자의 좋아요 여부 */
@Data
public class PostLikeResponse {
  // 해당 게시글에 등록된 전체 좋아요 수
  private long likeCount;

  // 로그인 사용자가 해당 게시글에 좋아요를 눌렀으면 true
  private boolean likedByMe;
}
