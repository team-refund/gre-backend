package com.teamrefund.gre.dto.response.community;

import java.time.Instant;
import lombok.Data;

/** 커뮤니티 홈과 게시판(목록)에서 표시할 게시글 한 건당의 정보 */
@Data
public class PostSummaryResponse {
  private Long postId;
  private String boardType; // 게시글이 속한 게시판 종류(FREE, QUESTIONS, DISPUTES)
  private String title;
  private String questionStatus; // 질문게시판의 진행 상태
  private Long authorId;
  private Integer viewCount; // 게시글 조회수
  private Instant createdAt;
}
