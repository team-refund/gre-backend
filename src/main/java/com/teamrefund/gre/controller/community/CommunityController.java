package com.teamrefund.gre.controller.community;

import com.teamrefund.gre.dto.request.community.CommentRequest;
import com.teamrefund.gre.dto.request.community.PostRequest;
import com.teamrefund.gre.dto.request.community.QuestionStatusRequest;
import com.teamrefund.gre.dto.response.community.CommentResponse;
import com.teamrefund.gre.dto.response.community.DisputePostResponse;
import com.teamrefund.gre.dto.response.community.FreePostResponse;
import com.teamrefund.gre.dto.response.community.PageResponse;
import com.teamrefund.gre.dto.response.community.Pager;
import com.teamrefund.gre.dto.response.community.PostSummaryResponse;
import com.teamrefund.gre.dto.response.community.QuestionPostResponse;
import com.teamrefund.gre.entity.community.CommunityComment;
import com.teamrefund.gre.entity.community.DisputePost;
import com.teamrefund.gre.entity.community.FreePost;
import com.teamrefund.gre.entity.community.QuestionPost;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.exception.ErrorCode;
import com.teamrefund.gre.service.community.CommunityService;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/community")
@RequiredArgsConstructor
public class CommunityController {
  private final CommunityService communityService;

  @GetMapping("/me")
  public ResponseEntity<Map<String, Long>> getCurrentUser(Authentication authentication) {
    long userId = communityService.getUserId(authentication.getName());
    return ResponseEntity.ok(Map.of("userId", userId));
  }

  // 게시판별 최신 게시글을 미리 조회
  @GetMapping("/preview")
  public ResponseEntity<Map<String, List<PostSummaryResponse>>> getPreview() {
    Map<String, List<PostSummaryResponse>> preview = new LinkedHashMap<>();
    List<PostSummaryResponse> free = new ArrayList<>();
    for (FreePost post : communityService.latestFreePosts()) {
      PostSummaryResponse summary = new PostSummaryResponse();
      summary.setPostId(post.getId());
      summary.setBoardType("FREE");
      summary.setTitle(post.getTitle());
      summary.setAuthorId(post.getUserId());
      summary.setViewCount(post.getViewCount());
      summary.setCreatedAt(post.getCreatedAt());
      free.add(summary);
    }
    preview.put("free", free);

    List<PostSummaryResponse> questions = new ArrayList<>();
    for (QuestionPost post : communityService.latestQuestionPosts()) {
      PostSummaryResponse summary = new PostSummaryResponse();
      summary.setPostId(post.getId());
      summary.setBoardType("QUESTIONS");
      summary.setTitle(post.getTitle());
      summary.setAuthorId(post.getUserId());
      summary.setViewCount(post.getViewCount());
      summary.setCreatedAt(post.getCreatedAt());
      summary.setQuestionStatus(post.getQuestionPostsQuestionStatus());
      questions.add(summary);
    }
    preview.put("questions", questions);

    List<PostSummaryResponse> disputes = new ArrayList<>();
    for (DisputePost post : communityService.latestDisputePosts()) {
      PostSummaryResponse summary = new PostSummaryResponse();
      summary.setPostId(post.getId());
      summary.setBoardType("DISPUTES");
      summary.setTitle(post.getTitle());
      summary.setAuthorId(post.getUserId());
      summary.setViewCount(post.getViewCount());
      summary.setCreatedAt(post.getCreatedAt());
      disputes.add(summary);
    }
    preview.put("disputes", disputes);

    return ResponseEntity.ok(preview);
  }

  // 게시판의 게시글 목록을 한 페이지씩 조회
  @GetMapping("/{boardType:free|questions|disputes}/posts")
  public ResponseEntity<PageResponse<PostSummaryResponse>> listPosts(
      @PathVariable("boardType") String boardType,
      @RequestParam(name = "pageNo", defaultValue = "1") int pageNo) {
    List<PostSummaryResponse> items = new ArrayList<>();
    Pager pager = new Pager(0, pageNo);

    switch (boardType) {
      case "free":
        pager = new Pager(communityService.pagingFreePostTotalRows(), pageNo);
        List<FreePost> freePosts =
            communityService.listFreePosts(pager.getSize(), pager.getStartRowIndex());
        for (FreePost dbPost : freePosts) {
          PostSummaryResponse summary = new PostSummaryResponse();
          summary.setPostId(dbPost.getId());
          summary.setBoardType("FREE");
          summary.setTitle(dbPost.getTitle());
          summary.setAuthorId(dbPost.getUserId());
          summary.setViewCount(dbPost.getViewCount());
          summary.setCreatedAt(dbPost.getCreatedAt());
          items.add(summary);
        }
        break;

      case "questions":
        pager = new Pager(communityService.pagingQuestionPostTotalRows(), pageNo);
        List<QuestionPost> questionPosts =
            communityService.listQuestionPosts(pager.getSize(), pager.getStartRowIndex());
        for (QuestionPost dbPost : questionPosts) {
          PostSummaryResponse summary = new PostSummaryResponse();
          summary.setPostId(dbPost.getId());
          summary.setBoardType("QUESTIONS");
          summary.setQuestionStatus(dbPost.getQuestionPostsQuestionStatus());
          summary.setTitle(dbPost.getTitle());
          summary.setAuthorId(dbPost.getUserId());
          summary.setViewCount(dbPost.getViewCount());
          summary.setCreatedAt(dbPost.getCreatedAt());
          items.add(summary);
        }
        break;

      case "disputes":
        pager = new Pager(communityService.pagingDisputePostTotalRows(), pageNo);
        List<DisputePost> disputePosts =
            communityService.listDisputePosts(pager.getSize(), pager.getStartRowIndex());
        for (DisputePost dbPost : disputePosts) {
          PostSummaryResponse summary = new PostSummaryResponse();
          summary.setPostId(dbPost.getId());
          summary.setBoardType("DISPUTES");
          summary.setTitle(dbPost.getTitle());
          summary.setAuthorId(dbPost.getUserId());
          summary.setViewCount(dbPost.getViewCount());
          summary.setCreatedAt(dbPost.getCreatedAt());
          items.add(summary);
        }
        break;
      default:
        throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }

    return ResponseEntity.ok(new PageResponse<>(items, pager));
  }

  // 선택한 게시판에 글을 작성합니다.
  @PostMapping("/{boardType}/posts")
  public ResponseEntity<?> createPost(
      @PathVariable("boardType") String boardType,
      @RequestBody PostRequest request,
      Authentication authentication) {
    long userId = communityService.getUserId(authentication.getName());
    long savedId = 0;
    switch (boardType) {
      case "free":
        FreePost postfree = new FreePost();
        postfree.setUserId(userId);
        postfree.setTitle(request.getTitle());
        postfree.setContent(request.getContent());
        savedId = communityService.createFreePost(postfree);
        break;
      case "questions":
        QuestionPost postquestions = new QuestionPost();
        postquestions.setUserId(userId);
        postquestions.setTitle(request.getTitle());
        postquestions.setContent(request.getContent());
        postquestions.setQuestionCategory(request.getQuestionCategory());
        savedId = communityService.createQuestionPost(postquestions);
        break;
      case "disputes":
        DisputePost postdisputes = new DisputePost();
        postdisputes.setUserId(userId);
        postdisputes.setTitle(request.getTitle());
        postdisputes.setContent(request.getContent());
        postdisputes.setMerchantName(request.getMerchantName());
        postdisputes.setPurchaseSite(request.getPurchaseSite());
        postdisputes.setDisputeType(request.getDisputeType());
        postdisputes.setDisputePostsResolutionStatus(request.getResolutionStatus());
        savedId = communityService.createDisputePost(postdisputes);
        break;
      default:
        throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
    // 등록 결과를 보여주기 위한 조회이므로 조회수는 늘리지 않음(false)
    return ResponseEntity.status(HttpStatus.CREATED)
        .body(getPostResponse(boardType, savedId, false).getBody());
  }

  // 게시글 상세 정보를 조회합니다.
  @GetMapping("/{boardType:free|questions|disputes}/posts/{postId}")
  public ResponseEntity<?> getPost(
      @PathVariable("boardType") String boardType, @PathVariable("postId") Long postId) {
    // 사용자가 상세 조회를 요청했으므로 조회수 증가(true)
    return getPostResponse(boardType, postId, true);
  }

  // 상세 GET만 조회수를 증가. 등록·수정·채택 후 응답 조회에서는 증가하지 않음
  // increaseViewCount가 true면 조회수 증가, false면 기존 조회수로 응답 구성
  private ResponseEntity<?> getPostResponse(
      String boardType, Long postId, boolean increaseViewCount) {
    switch (boardType) {
      case "free":
        FreePost freePost = communityService.getFreePost(postId);
        if (increaseViewCount) {
          communityService.increaseViewCount(boardType, postId);
          freePost.setViewCount(freePost.getViewCount() + 1);
        }
        FreePostResponse freeResponse = new FreePostResponse();
        freeResponse.setBoardType("FREE");
        freeResponse.setPostId(freePost.getId());
        freeResponse.setTitle(freePost.getTitle());
        freeResponse.setContent(freePost.getContent());
        freeResponse.setAuthorId(freePost.getUserId());
        freeResponse.setViewCount(freePost.getViewCount());
        freeResponse.setCreatedAt(freePost.getCreatedAt());
        freeResponse.setUpdatedAt(freePost.getUpdatedAt());
        return ResponseEntity.ok(freeResponse);

      case "questions":
        QuestionPost questionsPost = communityService.getQuestionPost(postId);
        if (increaseViewCount) {
          communityService.increaseViewCount(boardType, postId);
          questionsPost.setViewCount(questionsPost.getViewCount() + 1);
        }
        QuestionPostResponse questionsResponse = new QuestionPostResponse();
        questionsResponse.setBoardType("QUESTIONS");
        questionsResponse.setPostId(questionsPost.getId());
        questionsResponse.setTitle(questionsPost.getTitle());
        questionsResponse.setContent(questionsPost.getContent());
        questionsResponse.setAuthorId(questionsPost.getUserId());
        questionsResponse.setViewCount(questionsPost.getViewCount());
        questionsResponse.setCreatedAt(questionsPost.getCreatedAt());
        questionsResponse.setUpdatedAt(questionsPost.getUpdatedAt());
        questionsResponse.setQuestionCategory(questionsPost.getQuestionCategory());
        questionsResponse.setQuestionStatus(questionsPost.getQuestionPostsQuestionStatus());
        questionsResponse.setCheckedCommentId(questionsPost.getCheckedCommentId());
        questionsResponse.setResolvedAt(questionsPost.getResolvedAt());
        return ResponseEntity.ok(questionsResponse);

      case "disputes":
        DisputePost disputesPost = communityService.getDisputePost(postId);
        if (increaseViewCount) {
          communityService.increaseViewCount(boardType, postId);
          disputesPost.setViewCount(disputesPost.getViewCount() + 1);
        }
        DisputePostResponse disputesResponse = new DisputePostResponse();
        disputesResponse.setBoardType("DISPUTES");
        disputesResponse.setPostId(disputesPost.getId());
        disputesResponse.setTitle(disputesPost.getTitle());
        disputesResponse.setContent(disputesPost.getContent());
        disputesResponse.setAuthorId(disputesPost.getUserId());
        disputesResponse.setViewCount(disputesPost.getViewCount());
        disputesResponse.setCreatedAt(disputesPost.getCreatedAt());
        disputesResponse.setUpdatedAt(disputesPost.getUpdatedAt());
        disputesResponse.setMerchantName(disputesPost.getMerchantName());
        disputesResponse.setPurchaseSite(disputesPost.getPurchaseSite());
        disputesResponse.setDisputeType(disputesPost.getDisputeType());
        disputesResponse.setResolutionStatus(disputesPost.getDisputePostsResolutionStatus());
        return ResponseEntity.ok(disputesResponse);
    }
    throw new BusinessException(ErrorCode.INVALID_REQUEST);
  }

  // 본인이 작성한 게시글을 수정합니다.
  @PutMapping("/{boardType}/posts/{postId}")
  public ResponseEntity<?> updatePost(
      @PathVariable("boardType") String boardType,
      @PathVariable("postId") Long postId,
      @RequestBody PostRequest request,
      Authentication authentication) {
    long userId = communityService.getUserId(authentication.getName());
    long savedId = 0;
    switch (boardType) {
      case "free":
        FreePost postfree = new FreePost();
        postfree.setUserId(userId);
        postfree.setTitle(request.getTitle());
        postfree.setContent(request.getContent());
        postfree.setId(postId);
        communityService.updateFreePost(postfree);
        savedId = postId;
        break;
      case "questions":
        QuestionPost postquestions = new QuestionPost();
        postquestions.setUserId(userId);
        postquestions.setTitle(request.getTitle());
        postquestions.setContent(request.getContent());
        postquestions.setQuestionCategory(request.getQuestionCategory());
        postquestions.setId(postId);
        communityService.updateQuestionPost(postquestions);
        savedId = postId;
        break;
      case "disputes":
        DisputePost postdisputes = new DisputePost();
        postdisputes.setUserId(userId);
        postdisputes.setTitle(request.getTitle());
        postdisputes.setContent(request.getContent());
        postdisputes.setMerchantName(request.getMerchantName());
        postdisputes.setPurchaseSite(request.getPurchaseSite());
        postdisputes.setDisputeType(request.getDisputeType());
        postdisputes.setDisputePostsResolutionStatus(request.getResolutionStatus());
        postdisputes.setId(postId);
        communityService.updateDisputePost(postdisputes);
        savedId = postId;
        break;
      default:
        throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
    // 수정 결과를 다시 보여주는 것이므로 조회수는 늘리지 않음
    return getPostResponse(boardType, savedId, false);
  }

  // 본인이 작성한 게시글을 삭제합니다.
  @DeleteMapping("/{boardType}/posts/{postId}")
  public ResponseEntity<Void> deletePost(
      @PathVariable("boardType") String boardType,
      @PathVariable("postId") Long postId,
      Authentication authentication) {
    long userId = communityService.getUserId(authentication.getName());
    switch (boardType) {
      case "free":
        communityService.deleteFreePost(postId, userId);
        break;
      case "questions":
        communityService.deleteQuestionPost(postId, userId);
        break;
      case "disputes":
        communityService.deleteDisputePost(postId, userId);
        break;
      default:
        throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
    return ResponseEntity.noContent().build();
  }

  // 질문의 해결 상태와 채택 댓글을 변경합니다.
  @PutMapping("/questions/posts/{postId}/status")
  public ResponseEntity<?> updateQuestionStatus(
      @PathVariable("postId") Long postId,
      @RequestBody QuestionStatusRequest request,
      Authentication authentication) {
    communityService.updateQuestionStatus(
        postId,
        communityService.getUserId(authentication.getName()),
        request.getQuestionStatus(),
        request.getCheckedCommentId());
    // 채택·해제 결과를 다시 보여주는 것이므로 조회수는 늘리지 않음
    return getPostResponse("questions", postId, false);
  }

  // 게시글의 댓글 목록을 한 페이지씩 조회합니다.
  @GetMapping("/{boardType}/posts/{postId}/comments")
  public ResponseEntity<PageResponse<CommentResponse>> listComments(
      @PathVariable("boardType") String boardType,
      @PathVariable("postId") Long postId,
      @RequestParam(name = "pageNo", defaultValue = "1") int pageNo) {
    Pager pager = new Pager(communityService.pagingCommentTotalRows(boardType, postId), pageNo);
    List<CommunityComment> comments =
        communityService.listComments(boardType, postId, pager.getSize(), pager.getStartRowIndex());
    List<CommentResponse> responses = new ArrayList<>();
    for (CommunityComment comment : comments) {
      CommentResponse response = new CommentResponse();
      response.setCommentId(comment.getId());
      response.setPostId(postId);
      response.setBoardType(boardType.toUpperCase());
      response.setAuthorId(comment.getUserId());
      response.setContent(comment.getContent());
      response.setCreatedAt(comment.getCreatedAt());
      response.setUpdatedAt(comment.getUpdatedAt());
      responses.add(response);
    }
    return ResponseEntity.ok(new PageResponse<>(responses, pager));
  }

  // 질문의 채택된 답변을 댓글 페이지와 관계없이 조회합니다.
  @GetMapping("/questions/posts/{postId}/accepted-answer")
  public ResponseEntity<CommentResponse> getAcceptedAnswer(@PathVariable("postId") Long postId) {
    CommunityComment comment = communityService.getAcceptedAnswer(postId);
    if (comment == null) return ResponseEntity.noContent().build();
    CommentResponse response = new CommentResponse();
    response.setCommentId(comment.getId());
    response.setPostId(postId);
    response.setBoardType("QUESTIONS");
    response.setAuthorId(comment.getUserId());
    response.setContent(comment.getContent());
    response.setCreatedAt(comment.getCreatedAt());
    response.setUpdatedAt(comment.getUpdatedAt());
    return ResponseEntity.ok(response);
  }

  // 게시글에 댓글을 작성합니다.
  @PostMapping("/{boardType}/posts/{postId}/comments")
  public ResponseEntity<CommentResponse> createComment(
      @PathVariable("boardType") String boardType,
      @PathVariable("postId") Long postId,
      @RequestBody CommentRequest request,
      Authentication authentication) {
    CommunityComment comment = new CommunityComment();
    comment.setUserId(communityService.getUserId(authentication.getName()));
    comment.setContent(request.getContent());
    switch (boardType) {
      case "free":
        comment.setFreePostId(postId);
        break;
      case "questions":
        comment.setQuestionPostId(postId);
        break;
      case "disputes":
        comment.setDisputePostId(postId);
        break;
      default:
        throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
    CommunityComment saved = communityService.createComment(comment);
    CommentResponse response = new CommentResponse();
    response.setCommentId(saved.getId());
    response.setPostId(postId);
    response.setBoardType(boardType.toUpperCase());
    response.setAuthorId(saved.getUserId());
    response.setContent(saved.getContent());
    response.setCreatedAt(saved.getCreatedAt());
    response.setUpdatedAt(saved.getUpdatedAt());
    return ResponseEntity.status(HttpStatus.CREATED).body(response);
  }

  // 본인이 작성한 댓글을 수정합니다.
  @PutMapping("/comments/{commentId}")
  public ResponseEntity<Void> updateComment(
      @PathVariable("commentId") Long commentId,
      @RequestBody CommentRequest request,
      Authentication authentication) {
    communityService.updateComment(
        commentId, communityService.getUserId(authentication.getName()), request.getContent());
    return ResponseEntity.noContent().build();
  }

  // 본인이 작성한 댓글을 삭제합니다.
  @DeleteMapping("/comments/{commentId}")
  public ResponseEntity<Void> deleteComment(
      @PathVariable("commentId") Long commentId, Authentication authentication) {
    communityService.deleteComment(commentId, communityService.getUserId(authentication.getName()));
    return ResponseEntity.noContent().build();
  }
}
