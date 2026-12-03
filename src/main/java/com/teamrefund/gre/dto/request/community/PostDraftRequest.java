package com.teamrefund.gre.dto.request.community;

import lombok.Data;

/** 사건 자료를 바탕으로 게시글 초안을 생성하거나 수정할 때 받는 요청입니다. */
@Data
public class PostDraftRequest {
  // 초안 작성에 참고할 본인 사건 ID
  private Long caseId;

  // 작성할 게시판 종류. questions: 질문게시판, disputes: 피해사례공유게시판
  private String boardType;

  // 현재 작성 중인 본문. 최초 생성 시 없으면 비워 두고, 수정 시 기존 초안을 전달
  private String currentContent;

  // 사용자의 작성·수정 요청. 예: "더 짧게 정리해 주세요."
  private String instructions;
}
