package com.teamrefund.gre.service.community;

import com.teamrefund.gre.ai.community.CommunityPostDraftAgent;
import com.teamrefund.gre.dao.cases.CaseDao;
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

  // 사건 상세와 동일하게 가장 최근 AI 실행 조회
  private final OrchestratorRunDao orchestratorRunDao;

  // 사건 상세에서 사용하는 사건 요약 추출 기능 재사용
  private final OrchestratorRunQueryService orchestratorRunQueryService;

  // 사건 자료를 바탕으로 본문 초안을 작성하는 Agent
  private final CommunityPostDraftAgent communityPostDraftAgent;

  // 본인 사건의 자료를 조회한 뒤 AI로 게시글 본문 초안을 생성
  public PostDraftResponse generateDraft(String loginId, PostDraftRequest request) {
    if (request == null || request.getCaseId() == null || request.getCaseId() <= 0) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
    String boardType = request.getBoardType();
    if (!"questions".equals(boardType) && !"disputes".equals(boardType)) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }

    boolean hasCurrentContent = StringUtils.hasText(request.getCurrentContent());
    boolean hasInstructions = StringUtils.hasText(request.getInstructions());
    if (hasCurrentContent != hasInstructions) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }

    PostDraftSourceResult source = getDraftSource(loginId, request.getCaseId());
    String content;
    try {
      content =
          hasInstructions
              ? communityPostDraftAgent.revise(
                  boardType, source, request.getCurrentContent(), request.getInstructions())
              : communityPostDraftAgent.generate(boardType, source);
    } catch (RuntimeException exception) {
      var failure = new BusinessException(ErrorCode.COMMUNITY_POST_DRAFT_GENERATION_FAILED);
      failure.initCause(exception);
      throw failure;
    }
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

  // 본인 사건의 현재 상태와 사건 상세에서 사용하는 요약을 조회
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

    // 개인정보가 담긴 사건 엔티티 전체 대신 필요한 자료만 전달
    return new PostDraftSourceResult(refundCase.getId(), refundCase.getCasesStatus(), summary);
  }
}
