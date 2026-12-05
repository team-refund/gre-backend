package com.teamrefund.gre.entity.community;

import lombok.Data;

/** 게시글별 사용자 좋아요를 저장합니다. DB 테이블은 {@code community_post_likes}입니다. */
@Data
public class CommunityPostLike {
  // 세 필드가 함께 복합 기본키를 구성
  private String boardType;
  private Long postId;
  private Long userId;
}
