package com.teamrefund.gre.dao.community;

import com.teamrefund.gre.entity.community.CommunityComment;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface CommunityCommentDao {
  // 새 댓글 저장
  int insertComment(@Param("comment") CommunityComment comment);

  // 본인이 본인이 작성한 댓글(작성자 ID가 일치) 내용을 수정할 때 사용
  int updateComment(
      @Param("commentId") long commentId,
      @Param("userId") long userId,
      @Param("content") String content);

  // 본인이 작성한 댓글을 삭제
  int deleteComment(@Param("commentId") long commentId, @Param("userId") long userId);

  // 게시글 댓글 앞의 offset개를 건너뛰고 최대 size개 조회
  List<CommunityComment> findPageByPost(
      @Param("boardType") String boardType,
      @Param("postId") long postId,
      @Param("size") int size,
      @Param("offset") long offset);

  // 게시글의 전체 댓글 수를 조회. 더보기 버튼 표시 여부를 판단할 때 사용
  long countByPost(@Param("boardType") String boardType, @Param("postId") long postId);

  // 댓글 한 건을 조회
  CommunityComment findById(@Param("commentId") long commentId);

  // 게시글 삭제될 때 해당 게시글에 포함된 댓글들을 전부 삭제
  int deleteComentsByPostDelete(@Param("boardType") String boardType, @Param("postId") long postId);

  // 질문 게시글과 댓글을 삭제하기 전에 해당 질문의 채택 댓글 연결(checked_commentid)을 NULL로 변경
  int clearAcceptedComments(@Param("boardType") String boardType, @Param("postId") long postId);

  // 댓글 작성자가 본인 댓글을 삭제할 때 서비스에서 작성자를 확인한 뒤 호출
  // 해당 댓글을 채택한 질문의 checked_commentid를 NULL로 변경한 다음 댓글 삭제
  int clearAcceptedComment(@Param("commentId") long commentId);
}
