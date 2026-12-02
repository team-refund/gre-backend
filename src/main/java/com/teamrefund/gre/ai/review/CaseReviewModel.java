package com.teamrefund.gre.ai.review;

/** 외부 모델 호출 계약입니다. DB 조회와 결과 검증은 서비스에서 처리합니다. */
public interface CaseReviewModel {
  CaseReviewResult review(CaseReviewSource source);
}
