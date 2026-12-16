package com.teamrefund.gre.dao.cases;

import com.teamrefund.gre.entity.cases.CaseEvidence;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface CaseEvidenceDao {
  // 사건에 첨부한 증빙 정보를 등록하고 추가된 행 수를 반환
  int insertEvidence(CaseEvidence evidence);

  // 사건 ID와 증빙 ID로 검토할 증빙자료 한 건을 조회(등록시 자동 검토, 관리자 AI의 도구로서 재검토할때도 사용)
  CaseEvidence findByCaseIdAndEvidenceId(
      @Param("caseId") long caseId, @Param("evidenceId") long evidenceId);

  // 본인 사건에 첨부된 증빙 목록을 최신순으로 조회한다.
  List<CaseEvidence> findByCaseIdAndUserId(
      @Param("caseId") long caseId, @Param("userId") long userId);

  // 증빙자료의 상태: PENDING(저장 완료됬고, 검토 전), PROCESSING(검토 중), COMPLETED(성공), FAILED(실패)
  // PENDING, COMPLETED, FAILED 증빙을 PROCESSING으로 전환. 이미 분석 중이면 변경하지 않음
  int startAnalysis(
      @Param("caseId") long caseId,
      @Param("evidenceId") long evidenceId,
      @Param("analysisStatus") String analysisStatus);

  // PROCESSING 상태인 증빙자료에 검토 결과(description)를 저장하고 COMPLETED로 전환할 때 사용
  // 최초 description만 저장하며, 이미 설명이 있는 증빙의 재검토 결과는 저장하지 않음
  int completeAnalysis(
      @Param("caseId") long caseId,
      @Param("evidenceId") long evidenceId,
      @Param("description") String description,
      @Param("analysisStatus") String analysisStatus);

  String findDescription(@Param("caseId") long caseId, @Param("evidenceId") long evidenceId);

  // 재분석 성공 시 기존 description을 유지하고 상태만 COMPLETED로 전환
  int completeReanalysis(
      @Param("caseId") long caseId,
      @Param("evidenceId") long evidenceId,
      @Param("analysisStatus") String analysisStatus);

  // 최초 분석·재분석 실패 시 description을 유지하고 PROCESSING을 FAILED로 전환
  int failAnalysis(
      @Param("caseId") long caseId,
      @Param("evidenceId") long evidenceId,
      @Param("analysisStatus") String analysisStatus);

  int deleteByCaseId(@Param("caseId") long caseId);
}
