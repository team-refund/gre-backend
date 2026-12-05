package com.teamrefund.gre.dto.query.community;

import lombok.Data;

/** 최근 7일에 작성된 게시글의 인기 순위 조회 결과 */
@Data
public class PopularPostResult {
  private long postId;
  private String title;
  private long likeCount;
  private int viewCount;
}
