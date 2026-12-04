package com.teamrefund.gre.dto.response.community;

import lombok.Getter;

/** 게시판 목록의 페이지 정보와 조회 시작 위치를 계산합니다. */
@Getter
public class Pager {
  private final int pageNo;
  private final int size = 10;
  private final long totalRows;
  private final long totalPageNo;
  private final long startRowIndex;

  public Pager(long totalRows, int pageNo) {
    this.pageNo = pageNo;
    this.totalRows = totalRows;
    long totalPageNo = totalRows / size;
    if (totalRows % size != 0) {
      totalPageNo++;
    }
    this.totalPageNo = totalPageNo;

    long startRowNo = ((long) pageNo - 1) * size + 1;
    this.startRowIndex = startRowNo - 1;
  }
}
