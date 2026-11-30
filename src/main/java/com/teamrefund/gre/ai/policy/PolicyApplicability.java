package com.teamrefund.gre.ai.policy;

/** 정책 조항의 사건 적용 가능성입니다. 핵심 사실이 미확인이면 UNCERTAIN으로 구분합니다. */
public enum PolicyApplicability {
  /** 확인된 사실에 비추어 조항을 적용할 수 있습니다. */
  APPLICABLE,
  /** 핵심 사실이 확인되지 않아 적용 여부를 확정할 수 없습니다. */
  UNCERTAIN,
  /** 해당 조항을 적용할 수 없거나 관련이 없습니다. */
  NOT_APPLICABLE
}
