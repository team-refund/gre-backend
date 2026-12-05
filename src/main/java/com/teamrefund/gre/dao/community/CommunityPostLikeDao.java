package com.teamrefund.gre.dao.community;

import com.teamrefund.gre.dto.query.community.PopularPostResult;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface CommunityPostLikeDao {
  // 최근 7일에 작성된 글 중 좋아요순 또는 조회수순 상위 5개 조회
  List<PopularPostResult> findPopularPosts(
      @Param("boardType") String boardType, @Param("sort") String sort);

  // 로그인 사용자가 게시글에 좋아요를 등록
  int insertLike(
      @Param("boardType") String boardType,
      @Param("postId") long postId,
      @Param("userId") long userId);

  // 로그인 사용자가 해당 게시글에 누른 좋아요를 취소
  int deleteLike(
      @Param("boardType") String boardType,
      @Param("postId") long postId,
      @Param("userId") long userId);

  // 로그인 사용자가 해당 게시글에 좋아요를 눌렀는지 확인
  boolean existsLike(
      @Param("boardType") String boardType,
      @Param("postId") long postId,
      @Param("userId") long userId);

  // 해당 게시글에 등록된 전체 좋아요 수를 조회
  long countLikes(@Param("boardType") String boardType, @Param("postId") long postId);

  // 게시글을 삭제할 때 해당 게시글의 좋아요도 전부 삭제
  int deleteLikesByPost(@Param("boardType") String boardType, @Param("postId") long postId);
}
