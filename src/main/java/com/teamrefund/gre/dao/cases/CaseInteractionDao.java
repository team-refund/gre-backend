package com.teamrefund.gre.dao.cases;

import com.teamrefund.gre.entity.cases.CaseInteraction;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface CaseInteractionDao {
  int cancelPendingByCaseId(@Param("caseId") long caseId);

  // 사건 요약에 사용할 최근 사용자 답변을 조회한다.
  List<CaseInteraction> findAnsweredByCaseId(
      @Param("caseId") long caseId, @Param("limit") int limit);

  List<CaseInteraction> findPage(
      @Param("caseId") long caseId,
      @Param("status") String status,
      @Param("limit") int limit,
      @Param("offset") long offset);

  long count(@Param("caseId") long caseId, @Param("status") String status);

  CaseInteraction findById(
      @Param("caseId") long caseId, @Param("interactionId") long interactionId);

  // AI가 사건에 대해 사용자에게 추가 질문을 남길 때 사용
  int insertInteraction(CaseInteraction interaction);

  int insertRequirementUpdate(
      @Param("caseId") long caseId,
      @Param("runId") long runId,
      @Param("prompt") String prompt,
      @Param("requirement") String requirement);

  String findLatestRequirement(
      @Param("caseId") long caseId, @Param("triggerKeyPrefix") String triggerKeyPrefix);

  String findRequirementByRunId(
      @Param("caseId") long caseId,
      @Param("runId") long runId,
      @Param("triggerKeyPrefix") String triggerKeyPrefix);

  // 본인 사건에서 해당 Run이 생성한 최신 질문과 답변을 조회
  CaseInteraction findLatestByRunIdAndUserId(
      @Param("runId") long runId, @Param("userId") long userId);

  // 사용자가 본인 사건의 답변 대기 중인 질문에 답변을 제출할 때 사용
  int answerInteraction(
      @Param("caseId") long caseId,
      @Param("interactionId") long interactionId,
      @Param("userId") long userId,
      @Param("response") String response);

  int deleteByCaseId(@Param("caseId") long caseId);
}
