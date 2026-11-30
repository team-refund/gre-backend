package com.teamrefund.gre.ai.policy;

/** 검색된 정책 근거의 충분성 상태입니다. 거래 증빙의 충분성이나 환불 성공 여부와 구분합니다. */
public enum PolicySearchStatus {
  /** 요구를 검토하는 데 필요한 정책·절차 근거가 충분합니다. */
  EVIDENCE_SUFFICIENT,
  /** 필요한 정책·절차 근거 중 일부만 확인했습니다. */
  EVIDENCE_INSUFFICIENT,
  /** 관련 정책 근거를 찾지 못했습니다. */
  POLICY_NOT_FOUND,
  /** 정책 근거의 충분성을 아직 평가하지 않았습니다. */
  NOT_ASSESSED,
  /** 작업 실행에 실패했습니다. */
  FAILED
}
