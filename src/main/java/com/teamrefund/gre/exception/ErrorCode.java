package com.teamrefund.gre.exception;

import static org.springframework.http.HttpStatus.BAD_GATEWAY;
import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.CONFLICT;
import static org.springframework.http.HttpStatus.INTERNAL_SERVER_ERROR;
import static org.springframework.http.HttpStatus.NOT_FOUND;
import static org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

@Getter
@RequiredArgsConstructor
public enum ErrorCode {
  INVALID_REQUEST(BAD_REQUEST, "요청 값이 올바르지 않습니다."),
  UNAUTHORIZED(HttpStatus.UNAUTHORIZED, "인증이 필요합니다."),
  FORBIDDEN(HttpStatus.FORBIDDEN, "접근 권한이 없습니다."),
  ORCHESTRATOR_RUN_NOT_FOUND(HttpStatus.NOT_FOUND, "실행을 찾을 수 없습니다."),
  ORCHESTRATOR_RETRY_CONFLICT(HttpStatus.CONFLICT, "현재 실행은 재실행할 수 없습니다. 최신 실행 상태를 확인해 주세요."),
  CASE_REGISTRATION_FAILED(INTERNAL_SERVER_ERROR, "사건을 등록하지 못했습니다."),
  CASE_INTERACTION_NOT_FOUND(NOT_FOUND, "추가 정보 요청을 찾을 수 없습니다."),
  CASE_NOT_FOUND(NOT_FOUND, "사건을 찾을 수 없습니다."),
  CASE_REQUIREMENT_CONFLICT(CONFLICT, "현재 사건 상태 또는 기존 요청과 충돌합니다."),
  CASE_EVIDENCE_NOT_FOUND(NOT_FOUND, "증빙을 찾을 수 없습니다."),
  CASE_EVIDENCE_SAVE_FAILED(INTERNAL_SERVER_ERROR, "증빙 사진을 저장하지 못했습니다."),
  CASE_EMAIL_MESSAGE_NOT_FOUND(NOT_FOUND, "사건 이메일을 찾을 수 없습니다."),
  CASE_LIFECYCLE_CONFLICT(CONFLICT, "현재 사건 상태에서는 이 작업을 할 수 없습니다."),
  EMAIL_DRAFT_GENERATION_FAILED(BAD_GATEWAY, "이메일 초안을 작성하지 못했습니다."),
  EMAIL_DRAFT_NOT_FOUND(NOT_FOUND, "이메일 초안을 찾을 수 없습니다."),
  INVALID_CASE_STATE(CONFLICT, "현재 상태에서는 이메일 초안을 변경하거나 발송할 수 없습니다."),
  EMAIL_SEND_FAILED(BAD_GATEWAY, "Gmail에서 이메일 발송을 거절했습니다."),
  EMAIL_SEND_UNCONFIRMED(BAD_GATEWAY, "이메일 발송 결과를 확인할 수 없습니다."),
  GMAIL_OAUTH_UNAVAILABLE(SERVICE_UNAVAILABLE, "Gmail 연결 설정을 확인할 수 없습니다."),
  GMAIL_OAUTH_INVALID(BAD_REQUEST, "Gmail 동의 요청이 유효하지 않거나 거절되었습니다."),
  GMAIL_SCOPE_REQUIRED(BAD_REQUEST, "Gmail 읽기 및 작성 권한이 필요합니다."),
  GMAIL_REFRESH_TOKEN_REQUIRED(BAD_REQUEST, "Gmail을 다시 연결해 주세요."),
  GMAIL_PROFILE_LOOKUP_FAILED(BAD_GATEWAY, "Gmail 계정을 확인하지 못했습니다."),
  GMAIL_TOKEN_EXCHANGE_FAILED(BAD_GATEWAY, "Gmail 인증을 완료하지 못했습니다."),
  GMAIL_NOT_CONNECTED(CONFLICT, "Gmail을 먼저 연결해 주세요."),
  GMAIL_REAUTH_REQUIRED(CONFLICT, "Gmail을 다시 연결해 주세요."),
  GMAIL_TOKEN_REFRESH_FAILED(BAD_GATEWAY, "Gmail 인증을 갱신하지 못했습니다. 잠시 후 다시 시도해 주세요."),
  GMAIL_SEARCH_FAILED(BAD_GATEWAY, "Gmail 메일을 조회하지 못했습니다."),
  GMAIL_DRAFT_CREATE_FAILED(BAD_GATEWAY, "Gmail 초안 저장 결과를 확인하지 못했습니다."),
  GMAIL_THREAD_MERCHANT_MISMATCH(BAD_REQUEST, "사업자 이메일이 스레드의 송수신 내역에 없습니다."),
  POLICY_SEARCH_FAILED(BAD_GATEWAY, "정책 검색을 완료하지 못했습니다."),
  POLICY_REVIEW_FAILED(BAD_GATEWAY, "정책 검토 결과를 확인하지 못했습니다."),
  POLICY_RESULT_SAVE_FAILED(INTERNAL_SERVER_ERROR, "정책 검토 결과를 저장하지 못했습니다."),
  COMMUNITY_POST_NOT_FOUND(NOT_FOUND, "게시글을 찾을 수 없습니다."),
  COMMUNITY_POST_DRAFT_GENERATION_FAILED(BAD_GATEWAY, "게시글 초안을 작성하지 못했습니다."),
  COMMUNITY_POST_DRAFT_SOURCE_NOT_READY(CONFLICT, "사건 요약이 아직 준비되지 않았습니다. 분석 완료 후 다시 시도해 주세요."),
  COMMUNITY_COMMENT_NOT_FOUND(NOT_FOUND, "댓글을 찾을 수 없습니다."),
  COMMUNITY_ACCEPTED_COMMENT_DELETE_FORBIDDEN(HttpStatus.FORBIDDEN, "채택된 댓글은 삭제할 수 없습니다."),
  COMMUNITY_ACCEPTED_COMMENT_UPDATE_FORBIDDEN(HttpStatus.FORBIDDEN, "채택된 댓글은 수정할 수 없습니다."),
  COMMUNITY_WRITE_CONFLICT(CONFLICT, "게시글 또는 댓글이 변경되었습니다. 다시 조회해 주세요.");

  public String getCode() {
    return name();
  }

  private final HttpStatus status;
  private final String message;
}
