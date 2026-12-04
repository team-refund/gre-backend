package com.teamrefund.gre.dto.request.community;

import lombok.Data;

/** 사건 정보 없이 사용자가 입력한 메모나 본문을 다듬을 때 받는 요청입니다. */
@Data
public class PostPolishRequest {
  // 작성할 게시판 종류 (free, questions, disputes)
  private String boardType;

  // 다듬을 메모나 본문. 글쓰기 화면에 사용자가 입력한 내용을 전달
  private String currentContent;

  // 다듬은 본문에 반영할 수정 요청. 처음 다듬을 때는 비워 둠
  private String instructions;
}
