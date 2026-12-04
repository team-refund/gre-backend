package com.teamrefund.gre.dto.request.community;

import lombok.Data;

/** 사건 자료를 바탕으로 게시글 초안을 생성하거나 수정할 때 받는 요청입니다. */
@Data
public class PostDraftRequest {
  // 초안 작성에 참고할 본인 사건 ID
  private Long caseId;

  // 작성할 게시판 종류. questions: 질문게시판, disputes: 피해사례공유게시판
  private String boardType;

  // 수정할 기존 초안. 사건 자료로 최초 초안을 생성할 때는 비워 둠
  private String currentContent;

  // 기존 초안에 반영할 수정 요청. 최초 초안 생성 시에는 비워 둠
  private String instructions;
}
