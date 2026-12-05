package com.teamrefund.gre.dto.response.community;

import java.time.Instant;
import lombok.Data;

/** 커뮤니티 홈과 게시판(목록)에서 표시할 게시글 한 건당의 정보 */
@Data
public class PostSummaryResponse {
  // 피해사례공유 게시글의 해결 상태
  private String resolutionStatus;
  private Long postId;
  private String boardType; // 게시글이 속한 게시판 종류(FREE, QUESTIONS, DISPUTES)
  private String title;
  private String contentPreview; // 게시글 목록에서 한 줄로 표시할 본문 미리보기
  private String questionStatus; // 질문게시판의 진행 상태
  private Long authorId;
  private Integer viewCount; // 게시글 조회수
  private long likeCount; // 게시글 좋아요 수
  private Instant createdAt;
}
