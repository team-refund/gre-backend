package com.teamrefund.gre.tool;

import lombok.Getter;
import lombok.Setter;

/** 에이전트와 검색 툴이 한 번의 실행에서 공유하는 검색 완료 상태이다. */
@Getter
@Setter
public class PolicySearchState {
  private boolean completed;
}
