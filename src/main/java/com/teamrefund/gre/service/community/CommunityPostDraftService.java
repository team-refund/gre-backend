package com.teamrefund.gre.service.community;

import com.teamrefund.gre.ai.community.CommunityPostDraftAgent;
import com.teamrefund.gre.dao.cases.CaseDao;
import com.teamrefund.gre.dao.cases.CaseStatusHistoryDao;
import com.teamrefund.gre.dao.orchestrator.OrchestratorRunDao;
import com.teamrefund.gre.dto.query.community.PostDraftSourceResult;
import com.teamrefund.gre.dto.request.community.PostDraftRequest;
import com.teamrefund.gre.dto.response.community.PostDraftResponse;
import com.teamrefund.gre.entity.cases.Case;
import com.teamrefund.gre.entity.orchestrator.OrchestratorRun;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.exception.ErrorCode;
import com.teamrefund.gre.service.auth.ActiveUserService;
import com.teamrefund.gre.service.orchestrator.run.OrchestratorRunQueryService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

@Service
@RequiredArgsConstructor
public class CommunityPostDraftService {
  // 로그인 ID로 현재 사용자 ID 확인
  private final ActiveUserService activeUserService;

  // 본인 소유의 사건 정보와 현재 상태 조회
  private final CaseDao caseDao;

  // 본인 사건의 진행 이력 조회
  private final CaseStatusHistoryDao caseStatusHistoryDao;

  // 사건 상세와 동일하게 가장 최근 AI 실행 조회
  private final OrchestratorRunDao orchestratorRunDao;

  // 사건 상세에서 사용하는 사건 요약 추출 기능 재사용
  private final OrchestratorRunQueryService orchestratorRunQueryService;

  // 사건 자료를 바탕으로 본문 초안을 작성하는 Agent
  private final CommunityPostDraftAgent communityPostDraftAgent;

  // 본인 사건의 자료를 조회해 게시글 초안을 생성하거나 기존 초안을 수정
  public PostDraftResponse generateDraft(String loginId, PostDraftRequest request) {
    String boardType = request.getBoardType();
    boolean hasInstructions = StringUtils.hasText(request.getInstructions());

    PostDraftSourceResult source = getDraftSource(loginId, request.getCaseId());
    String content;
    try {
      // 수정 요청이 있으면 기존 초안에 반영하고, 없으면 사건 자료로 첫 초안을 생성
      content =
          hasInstructions
              ? communityPostDraftAgent.revise(
                  boardType, source, request.getCurrentContent(), request.getInstructions())
              : communityPostDraftAgent.generate(boardType, source);
    } catch (RuntimeException cause) {
      // 글쓰기 AI 실패로 전달하고 원래 예외는 추적할 수 있도록 보존
      var failure = new BusinessException(ErrorCode.COMMUNITY_POST_DRAFT_GENERATION_FAILED);
      failure.initCause(cause);
      throw failure;
    }
    return toDraftResponse(content);
  }

  // 사건 자료 없이 본문을 다듬거나 기존 결과에 수정 요청을 반영
  public PostDraftResponse polishDraft(
      String boardType, String currentContent, String instructions) {
    try {
      var result = communityPostDraftAgent.polish(boardType, currentContent, instructions);
      // AI가 처리 설명까지 반환했는지 확인. 본문은 아래 toDraftResponse에서 확인
      if (result == null || !StringUtils.hasText(result.getSummary())) {
        throw new BusinessException(ErrorCode.COMMUNITY_POST_DRAFT_GENERATION_FAILED);
      }
      var response = toDraftResponse(result.getContent());
      // 프론트에서 본문 미리보기와 채팅 답변을 따로 표시할 수 있도록 함께 반환
      response.setSummary(result.getSummary());
      return response;
    } catch (RuntimeException cause) {
      // AI 호출 중 발생한 예외를 글쓰기 AI 실패로 변환
      var failure = new BusinessException(ErrorCode.COMMUNITY_POST_DRAFT_GENERATION_FAILED);
      failure.initCause(cause);
      throw failure;
    }
  }

  // AI 응답에 본문이 있는지 확인하고 글쓰기 화면에서 미리 볼 초안으로 반환
  private PostDraftResponse toDraftResponse(String content) {
    if (!StringUtils.hasText(content)) {
      throw new BusinessException(ErrorCode.COMMUNITY_POST_DRAFT_GENERATION_FAILED);
    }

    PostDraftResponse response = new PostDraftResponse();
    response.setContent(content);
    return response;
  }

  // 인증된 로그인 ID로 활성 사용자 여부를 확인하고 사용자 ID 반환
  public long getUserId(String loginId) {
    return activeUserService.requireActiveUserId(loginId);
  }

  // 본인 사건의 현재 상태, 사건 상세 요약, 진행 이력을 조회
  public PostDraftSourceResult getDraftSource(String loginId, long caseId) {
    long userId = getUserId(loginId);
    Case refundCase = caseDao.findByIdAndUserId(caseId, userId);
    if (refundCase == null) throw new BusinessException(ErrorCode.CASE_NOT_FOUND);

    // 최신 실행에 요약이 없으면 과거 요약을 대신 사용하지 않음
    OrchestratorRun run = orchestratorRunDao.findLatestByCaseId(caseId);
    String summary = run == null ? null : orchestratorRunQueryService.getCaseSummary(run);
    if (!StringUtils.hasText(summary)) {
      throw new BusinessException(ErrorCode.COMMUNITY_POST_DRAFT_SOURCE_NOT_READY);
    }

    // 최신순 조회 결과를 사건 등록부터 읽을 수 있도록 오래된 순으로 전달
    var histories = caseStatusHistoryDao.findByCaseIdAndUserId(caseId, userId).reversed();
    return new PostDraftSourceResult(
        refundCase.getId(), refundCase.getCasesStatus(), summary, histories);
  }
}
