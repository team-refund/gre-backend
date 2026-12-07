package com.teamrefund.gre.dto.query.community;

import lombok.Data;

/** AI가 다듬은 본문과 사용자에게 보여줄 처리 설명입니다. */
@Data
public class PostPolishResult {
  // 본문 위 미리보기에 표시할 수정된 게시글 전체 내용
  private String content;
  // 채팅에 표시할 변경 내용 설명. 수정하지 않았다면 그 이유
  private String summary;
}
