package com.teamrefund.gre.dto.response.community;

import java.util.List;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** 게시글 또는 댓글 목록과 페이지 정보를 함께 반환합니다. */
@Getter
@RequiredArgsConstructor
public class PageResponse<T> {
  // 현재 페이지에서 조회한 목록
  private final List<T> data;
  // 전체 건수, 페이지 번호와 페이지 계산 결과
  private final Pager pager;
}
