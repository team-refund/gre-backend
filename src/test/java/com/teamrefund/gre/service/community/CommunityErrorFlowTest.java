package com.teamrefund.gre.service.community;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

import com.teamrefund.gre.controller.community.CommunityController;
import com.teamrefund.gre.dto.request.community.PostRequest;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.exception.ErrorCode;
import com.teamrefund.gre.exception.GlobalExceptionHandler;
import jakarta.servlet.ServletException;
import jakarta.validation.Validation;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

class CommunityErrorFlowTest {
  @Test
  void unknownSelectionValuesCurrentlyPassDtoValidation() {
    try (var factory = Validation.buildDefaultValidatorFactory()) {
      PostRequest request = new PostRequest();
      request.setTitle("test title");
      request.setContent("test content");
      request.setQuestionCategory("INVALID_CATEGORY");
      request.setDisputeType("INVALID_DAMAGE");
      request.setResolutionStatus("INVALID_STATUS");
      // Characterization test: only lengths are checked; allowed values are not checked yet.
      assertTrue(factory.getValidator().validate(request).isEmpty());
      request.setTitle(" ");
      assertFalse(factory.getValidator().validate(request).isEmpty());
    }
  }

  @Test
  void businessErrorsReturnTheirStatusAndCommonResponse() throws Exception {
    var service = mock(CommunityService.class);
    var mvc =
        standaloneSetup(new CommunityController(service))
            .setControllerAdvice(new GlobalExceptionHandler())
            .build();
    for (ErrorCode code :
        new ErrorCode[] {
          ErrorCode.INVALID_REQUEST,
          ErrorCode.FORBIDDEN,
          ErrorCode.COMMUNITY_POST_NOT_FOUND,
          ErrorCode.COMMUNITY_WRITE_CONFLICT
        }) {
      doThrow(new BusinessException(code)).when(service).getFreePost(1);
      mvc.perform(get("/api/community/free/posts/1"))
          .andExpect(status().is(code.getStatus().value()))
          .andExpect(jsonPath("$.code").value(code.name()))
          .andExpect(jsonPath("$.message").value(code.getMessage()))
          .andExpect(jsonPath("$.path").value("/api/community/free/posts/1"));
    }
  }

  @Test
  void unexpectedDatabaseFailureCurrentlyEscapesCommonHandler() {
    var service = mock(CommunityService.class);
    var failure = new DataAccessResourceFailureException("simulated database unavailable");
    when(service.getFreePost(1)).thenThrow(failure);
    var mvc =
        standaloneSetup(new CommunityController(service))
            .setControllerAdvice(new GlobalExceptionHandler())
            .build();
    // No generic exception handler: the servlet container must handle this failure.
    var exception =
        assertThrows(ServletException.class, () -> mvc.perform(get("/api/community/free/posts/1")));
    assertSame(failure, exception.getCause());
  }
}
