package com.teamrefund.gre.controller.community;

import com.teamrefund.gre.dto.request.community.CommentRequest;
import com.teamrefund.gre.dto.request.community.PostDraftRequest;
import com.teamrefund.gre.dto.request.community.PostPolishRequest;
import com.teamrefund.gre.dto.request.community.PostRequest;
import com.teamrefund.gre.dto.request.community.QuestionStatusRequest;
import com.teamrefund.gre.dto.response.community.CommentResponse;
import com.teamrefund.gre.dto.response.community.DisputePostResponse;
import com.teamrefund.gre.dto.response.community.FreePostResponse;
import com.teamrefund.gre.dto.response.community.PageResponse;
import com.teamrefund.gre.dto.response.community.Pager;
import com.teamrefund.gre.dto.response.community.PostDraftResponse;
import com.teamrefund.gre.dto.response.community.PostLikeResponse;
import com.teamrefund.gre.dto.response.community.PostSummaryResponse;
import com.teamrefund.gre.dto.response.community.QuestionPostResponse;
import com.teamrefund.gre.entity.community.CommunityComment;
import com.teamrefund.gre.entity.community.DisputePost;
import com.teamrefund.gre.entity.community.FreePost;
import com.teamrefund.gre.entity.community.QuestionPost;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.exception.ErrorCode;
import com.teamrefund.gre.service.community.CommunityPostDraftService;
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
  private final CommunityPostDraftService communityPostDraftService;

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
      summary.setContentPreview(createContentPreview(post.getContent()));
      summary.setAuthorId(post.getUserId());
      summary.setViewCount(post.getViewCount());
      summary.setCreatedAt(post.getCreatedAt());
      summary.setLikeCount(communityService.countPostLikes(getLikeBoardType("free"), post.getId()));
      free.add(summary);
    }
    preview.put("free", free);

    List<PostSummaryResponse> questions = new ArrayList<>();
    for (QuestionPost post : communityService.latestQuestionPosts()) {
      PostSummaryResponse summary = new PostSummaryResponse();
      summary.setPostId(post.getId());
      summary.setBoardType("QUESTIONS");
      summary.setTitle(post.getTitle());
      summary.setContentPreview(createContentPreview(post.getContent()));
      summary.setAuthorId(post.getUserId());
      summary.setViewCount(post.getViewCount());
      summary.setCreatedAt(post.getCreatedAt());
      summary.setQuestionStatus(post.getQuestionPostsQuestionStatus());
      summary.setLikeCount(
          communityService.countPostLikes(getLikeBoardType("questions"), post.getId()));
      questions.add(summary);
    }
    preview.put("questions", questions);

    List<PostSummaryResponse> disputes = new ArrayList<>();
    for (DisputePost post : communityService.latestDisputePosts()) {
      PostSummaryResponse summary = new PostSummaryResponse();
      summary.setPostId(post.getId());
      summary.setBoardType("DISPUTES");
      summary.setTitle(post.getTitle());
      summary.setContentPreview(createContentPreview(post.getContent()));
      summary.setAuthorId(post.getUserId());
      summary.setViewCount(post.getViewCount());
      summary.setCreatedAt(post.getCreatedAt());
      summary.setLikeCount(
          communityService.countPostLikes(getLikeBoardType("disputes"), post.getId()));
      disputes.add(summary);
    }
    preview.put("disputes", disputes);

    return ResponseEntity.ok(preview);
  }

  // 게시판의 게시글 목록을 한 페이지씩 조회
  @GetMapping("/{boardType:free|questions|disputes}/posts")
  public ResponseEntity<PageResponse<PostSummaryResponse>> listPosts(
      @PathVariable("boardType") String boardType,
      @RequestParam(name = "pageNo", defaultValue = "1") int pageNo,
      @RequestParam(name = "searchType", defaultValue = "content") String searchType,
      @RequestParam(name = "keyword", defaultValue = "") String keyword) {
    keyword = keyword.trim();
    if (!List.of("author", "content", "comment").contains(searchType)) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
    if (pageNo < 1) throw new BusinessException(ErrorCode.INVALID_REQUEST);
    List<PostSummaryResponse> items = new ArrayList<>();
    Pager pager;

    switch (boardType) {
      case "free":
        pager = new Pager(communityService.pagingFreePostTotalRows(searchType, keyword), pageNo);
        List<FreePost> freePosts =
            communityService.listFreePosts(
                pager.getSize(), pager.getStartRowIndex(), searchType, keyword);
        for (FreePost dbPost : freePosts) {
          PostSummaryResponse summary = new PostSummaryResponse();
          summary.setPostId(dbPost.getId());
          summary.setBoardType("FREE");
          summary.setTitle(dbPost.getTitle());
          summary.setContentPreview(createContentPreview(dbPost.getContent()));
          summary.setAuthorId(dbPost.getUserId());
          summary.setViewCount(dbPost.getViewCount());
          summary.setCreatedAt(dbPost.getCreatedAt());
          items.add(summary);
        }
        break;

      case "questions":
        pager =
            new Pager(communityService.pagingQuestionPostTotalRows(searchType, keyword), pageNo);
        List<QuestionPost> questionPosts =
            communityService.listQuestionPosts(
                pager.getSize(), pager.getStartRowIndex(), searchType, keyword);
        for (QuestionPost dbPost : questionPosts) {
          PostSummaryResponse summary = new PostSummaryResponse();
          summary.setPostId(dbPost.getId());
          summary.setBoardType("QUESTIONS");
          summary.setQuestionStatus(dbPost.getQuestionPostsQuestionStatus());
          summary.setTitle(dbPost.getTitle());
          summary.setContentPreview(createContentPreview(dbPost.getContent()));
          summary.setAuthorId(dbPost.getUserId());
          summary.setViewCount(dbPost.getViewCount());
          summary.setCreatedAt(dbPost.getCreatedAt());
          items.add(summary);
        }
        break;

      case "disputes":
        pager = new Pager(communityService.pagingDisputePostTotalRows(searchType, keyword), pageNo);
        List<DisputePost> disputePosts =
            communityService.listDisputePosts(
                pager.getSize(), pager.getStartRowIndex(), searchType, keyword);
        for (DisputePost dbPost : disputePosts) {
          PostSummaryResponse summary = new PostSummaryResponse();
          summary.setPostId(dbPost.getId());
          summary.setBoardType("DISPUTES");
          summary.setTitle(dbPost.getTitle());
          summary.setContentPreview(createContentPreview(dbPost.getContent()));
          summary.setAuthorId(dbPost.getUserId());
          summary.setViewCount(dbPost.getViewCount());
          summary.setCreatedAt(dbPost.getCreatedAt());
          items.add(summary);
        }
        break;
      default:
        throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }

    String likeBoardType = getLikeBoardType(boardType);
    for (PostSummaryResponse item : items) {
      item.setLikeCount(communityService.countPostLikes(likeBoardType, item.getPostId()));
    }
    return ResponseEntity.ok(new PageResponse<>(items, pager));
  }

  // 최근 7일에 작성된 글을 누적 좋아요순 또는 조회수순으로 조회
  @GetMapping("/{boardType:free|questions|disputes}/posts/popular")
  public ResponseEntity<List<PostSummaryResponse>> popularPosts(
      @PathVariable("boardType") String boardType,
      @RequestParam(name = "sort", defaultValue = "likes") String sort) {
    if (!sort.equals("likes") && !sort.equals("views")) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
    List<PostSummaryResponse> responses = new ArrayList<>();
    for (var post : communityService.listPopularPosts(getLikeBoardType(boardType), sort)) {
      PostSummaryResponse response = new PostSummaryResponse();
      response.setPostId(post.getPostId());
      response.setTitle(post.getTitle());
      response.setLikeCount(post.getLikeCount());
      response.setViewCount(post.getViewCount());
      responses.add(response);
    }
    return ResponseEntity.ok(responses);
  }

  // 상세 보조패널에 표시할 같은 게시판의 다른 글 조회
  @GetMapping("/{boardType:free|questions|disputes}/posts/{postId}/related")
  public ResponseEntity<List<PostSummaryResponse>> relatedPosts(
      @PathVariable("boardType") String boardType, @PathVariable("postId") long postId) {
    List<PostSummaryResponse> items = new ArrayList<>();
    switch (boardType) {
      case "free":
        {
          var current = requirePost(communityService.getFreePost(postId));
          for (var dbPost : communityService.listRelatedFreePosts(postId)) {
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
        }
      case "questions":
        {
          var current = requirePost(communityService.getQuestionPost(postId));
          for (var dbPost :
              communityService.listRelatedQuestionPosts(postId, current.getQuestionCategory())) {
            PostSummaryResponse summary = new PostSummaryResponse();
            summary.setPostId(dbPost.getId());
            summary.setBoardType("QUESTIONS");
            summary.setTitle(dbPost.getTitle());
            summary.setAuthorId(dbPost.getUserId());
            summary.setViewCount(dbPost.getViewCount());
            summary.setCreatedAt(dbPost.getCreatedAt());
            summary.setQuestionStatus(dbPost.getQuestionPostsQuestionStatus());
            items.add(summary);
          }
          break;
        }
      case "disputes":
        {
          var current = requirePost(communityService.getDisputePost(postId));
          for (var dbPost :
              communityService.listRelatedDisputePosts(postId, current.getDisputeType())) {
            PostSummaryResponse summary = new PostSummaryResponse();
            summary.setPostId(dbPost.getId());
            summary.setBoardType("DISPUTES");
            summary.setTitle(dbPost.getTitle());
            summary.setAuthorId(dbPost.getUserId());
            summary.setViewCount(dbPost.getViewCount());
            summary.setCreatedAt(dbPost.getCreatedAt());
            summary.setResolutionStatus(dbPost.getDisputePostsResolutionStatus());
            items.add(summary);
          }
          break;
        }
      default:
        throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
    return ResponseEntity.ok(items);
  }

  // 본인 사건을 바탕으로 게시글 본문 초안을 생성
  @PostMapping("/post-drafts")
  public ResponseEntity<PostDraftResponse> generatePostDraft(
      @RequestBody PostDraftRequest request, Authentication authentication) {
    String loginId = authentication.getName();
    return ResponseEntity.ok(communityPostDraftService.generateDraft(loginId, request));
  }

  // 게시판에 맞게 메모나 본문을 다듬고 적용할 초안을 반환
  @PostMapping("/post-drafts/polish")
  public ResponseEntity<PostDraftResponse> polishPostDraft(@RequestBody PostPolishRequest request) {
    String boardType = request.getBoardType();
    String currentContent = request.getCurrentContent();
    return ResponseEntity.ok(
        communityPostDraftService.polishDraft(
            boardType, currentContent, request.getInstructions()));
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
        requireAuthor(requirePost(communityService.getFreePost(postId)).getUserId(), userId);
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
        requireAuthor(requirePost(communityService.getQuestionPost(postId)).getUserId(), userId);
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
        requireAuthor(requirePost(communityService.getDisputePost(postId)).getUserId(), userId);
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
        requireAuthor(requirePost(communityService.getFreePost(postId)).getUserId(), userId);
        communityService.deleteFreePost(postId, userId);
        break;
      case "questions":
        requireAuthor(requirePost(communityService.getQuestionPost(postId)).getUserId(), userId);
        communityService.deleteQuestionPost(postId, userId);
        break;
      case "disputes":
        requireAuthor(requirePost(communityService.getDisputePost(postId)).getUserId(), userId);
        communityService.deleteDisputePost(postId, userId);
        break;
      default:
        throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
    return ResponseEntity.noContent().build();
  }

  // 게시글의 좋아요 수와 로그인 사용자의 좋아요 여부를 조회
  @GetMapping("/{boardType:free|questions|disputes}/posts/{postId}/likes")
  public ResponseEntity<PostLikeResponse> getPostLikes(
      @PathVariable("boardType") String boardType,
      @PathVariable("postId") long postId,
      Authentication authentication) {
    long userId = communityService.getUserId(authentication.getName());
    requireCommunityPost(boardType, postId);
    return ResponseEntity.ok(createPostLikeResponse(getLikeBoardType(boardType), postId, userId));
  }

  // 로그인 사용자의 좋아요를 등록하고 현재 좋아요 정보를 반환
  @PostMapping("/{boardType:free|questions|disputes}/posts/{postId}/likes")
  public ResponseEntity<PostLikeResponse> addPostLike(
      @PathVariable("boardType") String boardType,
      @PathVariable("postId") long postId,
      Authentication authentication) {
    long userId = communityService.getUserId(authentication.getName());
    requireCommunityPost(boardType, postId);
    String likeBoardType = getLikeBoardType(boardType);
    communityService.addPostLike(likeBoardType, postId, userId);
    return ResponseEntity.ok(createPostLikeResponse(likeBoardType, postId, userId));
  }

  // 로그인 사용자의 좋아요를 취소하고 현재 좋아요 정보를 반환
  @DeleteMapping("/{boardType:free|questions|disputes}/posts/{postId}/likes")
  public ResponseEntity<PostLikeResponse> removePostLike(
      @PathVariable("boardType") String boardType,
      @PathVariable("postId") long postId,
      Authentication authentication) {
    long userId = communityService.getUserId(authentication.getName());
    requireCommunityPost(boardType, postId);
    String likeBoardType = getLikeBoardType(boardType);
    communityService.removePostLike(likeBoardType, postId, userId);
    return ResponseEntity.ok(createPostLikeResponse(likeBoardType, postId, userId));
  }

  // 질문의 해결 상태와 채택 댓글을 변경합니다.
  @PutMapping("/questions/posts/{postId}/status")
  public ResponseEntity<?> updateQuestionStatus(
      @PathVariable("postId") Long postId,
      @RequestBody QuestionStatusRequest request,
      Authentication authentication) {
    long userId = communityService.getUserId(authentication.getName());
    requireAuthor(requirePost(communityService.getQuestionPost(postId)).getUserId(), userId);
    communityService.updateQuestionStatus(
        postId, request.getQuestionStatus(), request.getCheckedCommentId());
    // 채택·해제 결과를 다시 보여주는 것이므로 조회수는 늘리지 않음
    return getPostResponse("questions", postId, false);
  }

  // 게시글의 전체 댓글 목록을 조회합니다.
  @GetMapping("/{boardType}/posts/{postId}/comments")
  public ResponseEntity<List<CommentResponse>> listComments(
      @PathVariable("boardType") String boardType, @PathVariable("postId") Long postId) {
    requireCommunityPost(boardType, postId);
    List<CommunityComment> comments = communityService.listComments(boardType, postId);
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
    return ResponseEntity.ok(responses);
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
    requireCommunityPost(boardType, postId);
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
    long userId = communityService.getUserId(authentication.getName());
    requireEditableComment(
        commentId, userId, ErrorCode.COMMUNITY_ACCEPTED_COMMENT_UPDATE_FORBIDDEN);
    communityService.updateComment(commentId, userId, request.getContent());
    return ResponseEntity.noContent().build();
  }

  // 본인이 작성한 댓글을 삭제합니다.
  @DeleteMapping("/comments/{commentId}")
  public ResponseEntity<Void> deleteComment(
      @PathVariable("commentId") Long commentId, Authentication authentication) {
    long userId = communityService.getUserId(authentication.getName());
    requireEditableComment(
        commentId, userId, ErrorCode.COMMUNITY_ACCEPTED_COMMENT_DELETE_FORBIDDEN);
    communityService.deleteComment(commentId, userId);
    return ResponseEntity.noContent().build();
  }

  // 목록에서 보여줄 본문 미리보기. 줄바꿈과 연속 공백을 정리하고 최대 50자로 제한
  private String createContentPreview(String content) {
    // 본문이 없으면 빈 문자열 반환
    if (content == null) return "";
    // 줄바꿈·탭·연속 공백을 공백 하나로 바꾸고 앞뒤 공백 제거
    String preview = content.replaceAll("\\s+", " ").trim();
    // 이모지처럼 Java에서 두 칸을 차지하는 문자도 코드 포인트 하나로 계산
    int length = preview.codePointCount(0, preview.length());
    if (length > 50) {
      // 이모지의 문자 쌍이 중간에서 끊기지 않도록 처음 50개 코드 포인트만 반환
      return preview.substring(0, preview.offsetByCodePoints(0, 50)) + "…";
    }
    // 50자 이하면 정리한 본문을 그대로 반환. DB의 원문은 변경하지 않음
    return preview;
  }

  // 상세 GET만 조회수를 증가. 등록·수정·채택 후 응답 조회에서는 증가하지 않음
  // increaseViewCount가 true면 조회수 증가, false면 기존 조회수로 응답 구성
  private ResponseEntity<?> getPostResponse(
      String boardType, Long postId, boolean increaseViewCount) {
    switch (boardType) {
      case "free":
        FreePost freePost = requirePost(communityService.getFreePost(postId));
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
        QuestionPost questionsPost = requirePost(communityService.getQuestionPost(postId));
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
        DisputePost disputesPost = requirePost(communityService.getDisputePost(postId));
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

  // 좋아요 수와 사용자별 좋아요 여부를 응답 DTO로 변환
  private PostLikeResponse createPostLikeResponse(String boardType, long postId, long userId) {
    PostLikeResponse response = new PostLikeResponse();
    response.setLikeCount(communityService.countPostLikes(boardType, postId));
    response.setLikedByMe(communityService.isPostLikedByUser(boardType, postId, userId));
    return response;
  }

  // API의 게시판 구분을 좋아요 테이블에 저장하는 값으로 변환
  private String getLikeBoardType(String boardType) {
    switch (boardType) {
      case "free":
        return "free-posts";
      case "questions":
        return "question-posts";
      case "disputes":
        return "dispute-posts";
      default:
        throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
  }

  // 조회한 게시글이 없으면 예외를 발생시키고, 있으면 그대로 반환
  private <T> T requirePost(T post) {
    if (post == null) throw new BusinessException(ErrorCode.COMMUNITY_POST_NOT_FOUND);
    return post;
  }

  // 게시판 종류에 맞춰 댓글·좋아요의 대상 게시글이 존재하는지 확인
  private void requireCommunityPost(String boardType, long postId) {
    switch (boardType) {
      case "free":
        requirePost(communityService.getFreePost(postId));
        break;
      case "questions":
        requirePost(communityService.getQuestionPost(postId));
        break;
      case "disputes":
        requirePost(communityService.getDisputePost(postId));
        break;
      default:
        throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
  }

  // 게시글 또는 댓글의 작성자 ID가 현재 로그인한 사용자 ID와 일치하는지 확인
  private void requireAuthor(Long authorId, long userId) {
    if (authorId == null || authorId != userId) throw new BusinessException(ErrorCode.FORBIDDEN);
  }

  // 댓글의 존재와 작성자를 확인하고, 채택된 답변이면 수정 또는 삭제를 거절
  private void requireEditableComment(long commentId, long userId, ErrorCode acceptedError) {
    CommunityComment comment = communityService.getComment(commentId);
    if (comment == null) throw new BusinessException(ErrorCode.COMMUNITY_COMMENT_NOT_FOUND);
    requireAuthor(comment.getUserId(), userId);
    if (comment.getQuestionPostId() != null) {
      QuestionPost post =
          requirePost(communityService.getQuestionPost(comment.getQuestionPostId()));
      if (post.getCheckedCommentId() != null
          && post.getCheckedCommentId().longValue() == commentId) {
        throw new BusinessException(acceptedError);
      }
    }
  }
}
