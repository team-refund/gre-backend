package com.teamrefund.gre.ai.orchestrator;

/** 지휘자가 제안하는 다음 행동입니다. 사건 상태나 이메일 발송 승인과 구분합니다. */
public enum NextAction {
  /** 추가 정보나 증빙을 사용자에게 요청합니다. */
  REQUEST_USER_INFO,
  /** 정책 검색과 적용 가능성 검토를 요청합니다. */
  REVIEW_POLICY,
  /** 이메일 초안 작성을 요청합니다. */
  DRAFT_EMAIL,
  /** 사용자의 이메일 초안 승인을 기다립니다. */
  WAIT_FOR_APPROVAL,
  /** 판매자의 회신을 기다립니다. */
  WAIT_FOR_SELLER_REPLY,
  /** 사용자에게 실제 환불 여부를 확인합니다. */
  REQUEST_REFUND_CONFIRMATION,
  /** 피해구제 자료 작성을 요청합니다. */
  PREPARE_RELIEF_DOCUMENTS,
  /** 현재 Run을 종료합니다. 사건 해결 완료를 의미하지 않습니다. */
  FINISH_RUN
}
