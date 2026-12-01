package com.teamrefund.gre.ai.review;

/** 외부 모델 호출 계약입니다. DB 조회와 결과 검증은 서비스에서 처리합니다. */
public interface CaseReviewModel {
  CaseReviewResult review(CaseReviewSource source);

  /** 검증 오류 코드만 전달해 응답 형식과 출처를 교정합니다. */
  default CaseReviewResult review(CaseReviewSource source, String validationError) {
    return review(source);
  }
}
