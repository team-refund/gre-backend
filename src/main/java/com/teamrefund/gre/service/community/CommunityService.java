package com.teamrefund.gre.service.community;

import com.teamrefund.gre.dao.community.CommunityCommentDao;
import com.teamrefund.gre.dao.community.CommunityPostLikeDao;
import com.teamrefund.gre.dao.community.DisputePostDao;
import com.teamrefund.gre.dao.community.FreePostDao;
import com.teamrefund.gre.dao.community.QuestionPostDao;
import com.teamrefund.gre.dto.query.community.PopularPostResult;
import com.teamrefund.gre.entity.community.CommunityComment;
import com.teamrefund.gre.entity.community.CommunityPostLike;
import com.teamrefund.gre.entity.community.DisputePost;
import com.teamrefund.gre.entity.community.FreePost;
import com.teamrefund.gre.entity.community.QuestionPost;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.exception.ErrorCode;
import com.teamrefund.gre.service.auth.ActiveUserService;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class CommunityService {
  private final FreePostDao freePostDao;
  private final QuestionPostDao questionPostDao;
  private final DisputePostDao disputePostDao;
  private final CommunityCommentDao communityCommentDao;
  private final CommunityPostLikeDao communityPostLikeDao;
  private final ActiveUserService activeUserService;

  // 질문 작성자를 확인한 뒤 채택 댓글과 질문 상태를 함께 변경
  // checkedCommentId가 null이면 채택 연결 해제
  @Transactional
  public void updateQuestionStatus(long postId, String questionStatus, Integer checkedCommentId) {
    // 채택 댓글 변경할 때
    if (questionPostDao.updateCommentcheckedQuestionPost(postId, checkedCommentId) == 0) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }

    // 질문 상태(답변 완려여부) 변경할 때 사용
    questionPostDao.updateQuestionPostQEustionStatus(postId, questionStatus);
  }

  // 자유게시판 목록을 size개 조회. offset개를 건너뜀
  public List<FreePost> listFreePosts(int size, long offset) {
    return freePostDao.findPage(size, offset);
  }

  // 자유게시판 전체 게시글 수 조회. 전체 페이지 수 계산에 사용
  public long pagingFreePostTotalRows() {
    return freePostDao.countPosts();
  }

  // 검색어가 없으면 전체 목록, 있으면 검색 결과를 한 페이지 조회
  public List<FreePost> listFreePosts(int size, long offset, String searchType, String keyword) {
    if (keyword.isEmpty()) return freePostDao.findPage(size, offset);
    return freePostDao.findSearchPage(size, offset, searchType, keyword);
  }

  // 검색 조건에 맞는 전체 게시글 수 조회
  public long pagingFreePostTotalRows(String searchType, String keyword) {
    if (keyword.isEmpty()) return freePostDao.countPosts();
    return freePostDao.countSearchPosts(searchType, keyword);
  }

  // 자유게시판 게시글 상세 조회
  public FreePost getFreePost(long postId) {
    return freePostDao.findById(postId);
  }

  // 상세 화면에서 현재 글을 제외한 자유게시판 최신 글을 최대 5개 조회
  public List<FreePost> listRelatedFreePosts(long postId) {
    return freePostDao.findRelated(postId, 5);
  }

  // 질문게시판 목록을 size개 조회. offset개를 건너뜀
  public List<QuestionPost> listQuestionPosts(int size, long offset) {
    return questionPostDao.findPage(size, offset);
  }

  // 질문게시판 전체 게시글 수 조회. 전체 페이지 수 계산에 사용
  public long pagingQuestionPostTotalRows() {
    return questionPostDao.countPosts();
  }

  // 검색어가 없으면 전체 목록, 있으면 검색 결과를 한 페이지 조회
  public List<QuestionPost> listQuestionPosts(
      int size, long offset, String searchType, String keyword) {
    if (keyword.isEmpty()) return questionPostDao.findPage(size, offset);
    return questionPostDao.findSearchPage(size, offset, searchType, keyword);
  }

  // 검색 조건에 맞는 전체 게시글 수 조회
  public long pagingQuestionPostTotalRows(String searchType, String keyword) {
    if (keyword.isEmpty()) return questionPostDao.countPosts();
    return questionPostDao.countSearchPosts(searchType, keyword);
  }

  // 질문게시판 게시글 상세 조회
  public QuestionPost getQuestionPost(long postId) {
    return questionPostDao.findById(postId);
  }

  // 상세 화면에서 현재 글을 제외한 같은 질문 분류의 글을 최대 5개 조회
  public List<QuestionPost> listRelatedQuestionPosts(long postId, String category) {
    return questionPostDao.findRelated(postId, category, 5);
  }

  // 피해사례공유게시판 목록을 size개 조회. offset개를 건너뜀
  public List<DisputePost> listDisputePosts(int size, long offset) {
    return disputePostDao.findPage(size, offset);
  }

  // 피해사례공유게시판 전체 게시글 수 조회. 전체 페이지 수 계산에 사용
  public long pagingDisputePostTotalRows() {
    return disputePostDao.countPosts();
  }

  // 검색어가 없으면 전체 목록, 있으면 검색 결과를 한 페이지 조회
  public List<DisputePost> listDisputePosts(
      int size, long offset, String searchType, String keyword) {
    if (keyword.isEmpty()) return disputePostDao.findPage(size, offset);
    return disputePostDao.findSearchPage(size, offset, searchType, keyword);
  }

  // 검색 조건에 맞는 전체 게시글 수 조회
  public long pagingDisputePostTotalRows(String searchType, String keyword) {
    if (keyword.isEmpty()) return disputePostDao.countPosts();
    return disputePostDao.countSearchPosts(searchType, keyword);
  }

  // 피해사례공유게시판 게시글 상세 조회
  public DisputePost getDisputePost(long postId) {
    return disputePostDao.findById(postId);
  }

  // 상세 화면에서 현재 글을 제외한 같은 피해 유형의 글을 최대 5개 조회
  public List<DisputePost> listRelatedDisputePosts(long postId, String disputeType) {
    return disputePostDao.findRelated(postId, disputeType, 5);
  }

  // 최근 7일에 작성된 게시글의 인기 순위 조회
  public List<PopularPostResult> listPopularPosts(String boardType, String sort) {
    return communityPostLikeDao.findPopularPosts(boardType, sort);
  }

  // 게시글에 로그인 사용자의 좋아요를 등록. 이미 눌렀으면 추가하지 않음
  public void addPostLike(String boardType, long postId, long userId) {
    CommunityPostLike like = new CommunityPostLike();
    like.setBoardType(boardType);
    like.setPostId(postId);
    like.setUserId(userId);
    communityPostLikeDao.insertLike(like);
  }

  // 게시글에 로그인 사용자가 누른 좋아요를 취소
  public void removePostLike(String boardType, long postId, long userId) {
    communityPostLikeDao.deleteLike(boardType, postId, userId);
  }

  // 게시글에 등록된 전체 좋아요 수 조회
  public long countPostLikes(String boardType, long postId) {
    return communityPostLikeDao.countLikes(boardType, postId);
  }

  // 로그인 사용자가 해당 게시글에 좋아요를 눌렀는지 확인
  public boolean isPostLikedByUser(String boardType, long postId, long userId) {
    return communityPostLikeDao.existsLike(boardType, postId, userId);
  }

  // 인증된 로그인 ID로 댓글과 게시글 작성에 사용할 사용자 ID 조회
  public long getUserId(String loginId) {
    return activeUserService.requireActiveUserId(loginId);
  }

  // 게시글이 존재하는지 확인한 뒤 전체 댓글 목록을 조회
  public List<CommunityComment> listComments(String boardType, long postId) {
    return communityCommentDao.findPageByPost(boardType, postId);
  }

  // 댓글을 저장하고 등록된 댓글 정보를 조회
  public CommunityComment createComment(CommunityComment comment) {
    requireChanged(communityCommentDao.insertComment(comment));
    return communityCommentDao.findById(comment.getId());
  }

  // 게시글 작성자를 확인하고 댓글과 게시글을 함께 삭제
  @Transactional
  public void deleteFreePost(long postId, long userId) {
    communityPostLikeDao.deleteLikesByPost("free-posts", postId);
    communityCommentDao.deleteComentsByPostDelete("free", postId);
    requireChanged(freePostDao.deletePost(postId, userId));
  }

  // 게시글 작성자를 확인하고 댓글과 게시글을 함께 삭제
  @Transactional
  public void deleteQuestionPost(long postId, long userId) {
    communityPostLikeDao.deleteLikesByPost("question-posts", postId);
    // 채택 댓글을 먼저 해제해 댓글 삭제 시 외래 키 참조 정리
    communityCommentDao.clearAcceptedComments("questions", postId);
    communityCommentDao.deleteComentsByPostDelete("questions", postId);
    requireChanged(questionPostDao.deletePost(postId, userId));
  }

  // 게시글 작성자를 확인하고 댓글과 게시글을 함께 삭제
  @Transactional
  public void deleteDisputePost(long postId, long userId) {
    communityPostLikeDao.deleteLikesByPost("dispute-posts", postId);
    communityCommentDao.deleteComentsByPostDelete("disputes", postId);
    requireChanged(disputePostDao.deletePost(postId, userId));
  }

  // 본인 댓글인지 확인하고 수정. 질문에서 채택된 댓글은 수정 불가
  public CommunityComment updateComment(long commentId, long userId, String content) {
    if (communityCommentDao.updateComment(commentId, userId, content) == 0) {
      throw new BusinessException(ErrorCode.COMMUNITY_WRITE_CONFLICT);
    }
    return communityCommentDao.findById(commentId);
  }

  // 본인 댓글을 삭제하되, 질문에서 채택된 댓글은 삭제 불가
  @Transactional
  public void deleteComment(long commentId, long userId) {
    if (communityCommentDao.deleteComment(commentId, userId) == 0) {
      throw new BusinessException(ErrorCode.COMMUNITY_WRITE_CONFLICT);
    }
  }

  // 자유게시판 글을 저장하고 생성된 게시글 ID 반환
  public long createFreePost(FreePost post) {
    requireChanged(freePostDao.insertPost(post));
    return post.getId();
  }

  // 작성자 ID가 일치하는 자유게시판 글의 내용 수정
  public void updateFreePost(FreePost post) {
    requireChanged(freePostDao.updatePost(post));
  }

  // 질문게시판 글을 저장하고 생성된 게시글 ID 반환
  public long createQuestionPost(QuestionPost post) {
    requireChanged(questionPostDao.insertPost(post));
    return post.getId();
  }

  // 작성자 ID가 일치하는 질문게시판 글의 내용 수정
  public void updateQuestionPost(QuestionPost post) {
    requireChanged(questionPostDao.updatePost(post));
  }

  // 피해사례공유게시판 글을 저장하고 생성된 게시글 ID 반환
  public long createDisputePost(DisputePost post) {
    requireChanged(disputePostDao.insertPost(post));
    return post.getId();
  }

  // 작성자 ID가 일치하는 피해사례공유게시판 글의 내용 수정
  public void updateDisputePost(DisputePost post) {
    requireChanged(disputePostDao.updatePost(post));
  }

  // 커뮤니티 홈에 표시할 최신 글 최대 3건 조회
  public List<FreePost> latestFreePosts() {
    return freePostDao.findLatest(3);
  }

  // 커뮤니티 홈에 표시할 최신 글 최대 3건 조회
  public List<QuestionPost> latestQuestionPosts() {
    return questionPostDao.findLatest(3);
  }

  // 커뮤니티 홈에 표시할 최신 글 최대 3건 조회
  public List<DisputePost> latestDisputePosts() {
    return disputePostDao.findLatest(3);
  }

  public CommunityComment getComment(long commentId) {
    return communityCommentDao.findById(commentId);
  }

  // 게시판의 게시글의 조회수를 1 증가
  public void increaseViewCount(String boardType, long postId) {
    int changedRows;
    switch (boardType) {
      case "free":
        changedRows = freePostDao.increaseViewCount(postId);
        break;
      case "questions":
        changedRows = questionPostDao.increaseViewCount(postId);
        break;
      case "disputes":
        changedRows = disputePostDao.increaseViewCount(postId);
        break;
      default:
        throw new IllegalArgumentException("Unsupported board type");
    }
    requireChanged(changedRows);
  }

  // 등록·수정·삭제된 행이 정확히 1개인지 확인하고, 아니면 COMMUNITY_WRITE_CONFLICT 예외 발생
  private void requireChanged(int rows) {
    if (rows != 1) throw new BusinessException(ErrorCode.COMMUNITY_WRITE_CONFLICT);
  }
}
