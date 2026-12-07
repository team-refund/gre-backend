package com.teamrefund.gre.dao.community;

import com.teamrefund.gre.entity.community.QuestionPost;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface QuestionPostDao {
  // 새 게시글 저장
  int insertPost(QuestionPost post);

  // 본인이 작성한 글 수정/저장
  int updatePost(QuestionPost post);

  // 본인 글에서 삭제 버튼 눌렀을 때
  int deletePost(@Param("postId") long postId, @Param("userId") long userId);

  // 게시판의 최신 글을 최대 limit개 조회. 커뮤니티 홈에서 최근 3개 보여줄 때
  List<QuestionPost> findLatest(@Param("limit") int limit);

  // 게시글 상세에서 현재 글을 제외하고 같은 질문 분류의 최신 글을 최대 limit개 조회
  List<QuestionPost> findRelated(
      @Param("postId") long postId,
      @Param("questionCategory") String questionCategory,
      @Param("limit") int limit);

  // 게시글 앞의 offset개를 건너뛰고 최대 limit개 조회. 한페이지 보여주는거
  List<QuestionPost> findPage(@Param("limit") int limit, @Param("offset") long offset);

  // 게시판의 전체 게시글 수를 조회. 페이지 수 표시할 때 사용
  long countPosts();

  // 검색 조건에 맞는 게시글을 한 페이지 조회
  List<QuestionPost> findSearchPage(
      @Param("limit") int limit,
      @Param("offset") long offset,
      @Param("searchType") String searchType,
      @Param("keyword") String keyword);

  // 검색 결과의 전체 게시글 수 조회
  long countSearchPosts(@Param("searchType") String searchType, @Param("keyword") String keyword);

  // 게시글 상세 화면 열 때
  QuestionPost findById(@Param("postId") long postId);

  // 게시글 조회수를 1 증가시키고 변경된 행 수를 반환
  int increaseViewCount(@Param("postId") long postId);

  // 게시글 상태(채택여부) 바꿀 때
  int updateQuestionPostQEustionStatus(
      @Param("postId") long postId, @Param("questionStatus") String questionStatus);

  // 답변(comment) 채택할 때
  int updateCommentcheckedQuestionPost(
      @Param("postId") Long postId, @Param("checkedCommentid") Integer checkedCommentid);
}
