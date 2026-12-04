package com.teamrefund.gre.dto.response.community;

import lombok.Data;

/** AI가 생성하거나 수정한 게시글 초안을 반환합니다. 게시글 등록은 별도로 처리합니다. */
@Data
public class PostDraftResponse {
  // 사용자가 미리 보고 글쓰기 본문에 적용할 수 있는 초안
  private String content;
}
