package com.teamrefund.gre.service.image;

import com.teamrefund.gre.ai.analysis.EvidenceAnalysisResult;
import com.teamrefund.gre.ai.image.ImageAnalysisAgent;
import com.teamrefund.gre.ai.orchestrator.AgentResultStatus;
import com.teamrefund.gre.dao.cases.CaseEvidenceDao;
import com.teamrefund.gre.entity.cases.CaseEvidence;
import com.teamrefund.gre.service.cases.CaseService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

/** 테스트 컨트롤러와 관리자 AI의 Tool에서 공통으로 사용하는 증빙 사진 분석 서비스입니다. */
@Service
@Slf4j
public class ImageAnalysisService {
  // 로그인한 사용자의 사건인지 확인하고 증빙자료를 조회
  private final CaseService caseService;
  // DB의 분석 상태 변경과 최초 description 저장
  private final CaseEvidenceDao caseEvidenceDao;
  // 이미지 바이트를 AI에 전달하고 사진 설명을 반환
  private final ImageAnalysisAgent imageAnalysisAgent;
  // 상태 변경·결과 저장 작업을 트랜잭션으로 실행
  private final TransactionTemplate transactionTemplate;

  public ImageAnalysisService(
      CaseService caseService,
      CaseEvidenceDao caseEvidenceDao,
      ImageAnalysisAgent imageAnalysisAgent,
      PlatformTransactionManager transactionManager) {
    this.caseService = caseService;
    this.caseEvidenceDao = caseEvidenceDao;
    this.imageAnalysisAgent = imageAnalysisAgent;
    this.transactionTemplate = new TransactionTemplate(transactionManager);
  }

  // DB 상태 변경만 짧은 트랜잭션으로 처리
  // loginId: 요청 사용자, caseId: 사건 ID, evidenceId: 분석할 증빙자료 ID
  // 트랜잭션이 없는 호출 흐름에서 사용하며, AI 호출 전체를 트랜잭션으로 감싸지 않음
  public EvidenceAnalysisResult analyze(String loginId, long caseId, long evidenceId) {
    // 추가 확인 요청이 없는 호출. 아래의 매개변수 4개짜리 메서드에 null을 전달해 기본 사진 설명을 요청
    return analyze(loginId, caseId, evidenceId, null);
  }

  // analysisRequest: 관리자 AI가 사진에서 확인하려는 내용. 없으면 기본 사진 설명 작성
  // 위 메서드와 이름은 같고 매개변수가 다른 오버로딩 메서드. 실제 분석과 저장은 여기서 처리
  public EvidenceAnalysisResult analyze(
      String loginId, long caseId, long evidenceId, String analysisRequest) {
    // 본인 사건에 속한 증빙인지 확인하고 DB에 저장된 사진을 조회
    CaseEvidence evidence = caseService.getEvidence(loginId, caseId, evidenceId);
    // description이 null이거나 빈 문자열·공백뿐이면 최초 설명을 저장할 분석으로 판단
    boolean firstAnalysis = !StringUtils.hasText(evidence.getDescription());

    if (firstAnalysis) {
      // 최초 분석을 시작한 요청만 description을 저장할 수 있도록 상태 변경
      int started =
          transactionTemplate.execute(
              status -> caseEvidenceDao.startAnalysis(caseId, evidenceId, "PROCESSING"));
      // UPDATE된 행 수가 1이 아니면 분석을 시작하지 않음. 중복 실행 중인 경우도 해당
      if (started != 1) {
        return failed(
            caseId, evidenceId, "증빙 사진의 최초 분석을 시작할 수 없습니다.", "EVIDENCE_ANALYSIS_NOT_STARTED");
      }
    }

    // 사진을 AI에 전달
    try {
      // AI 호출 중에는 DB 트랜잭션을 유지하지 않음
      String description;
      // 추가 요청이 null·빈 문자열·공백이 아니면 사진과 함께 Agent에 전달
      if (StringUtils.hasText(analysisRequest)) {
        // 예: "주문번호를 확인해 주세요." → 해당 항목을 중심으로 사진 분석
        description =
            imageAnalysisAgent.analyze(
                evidence.getFileData(), evidence.getContentType(), analysisRequest);
      } else {
        // 추가 요청이 없으면 기존 방식대로 사진 전체의 설명을 작성
        description = imageAnalysisAgent.analyze(evidence.getFileData(), evidence.getContentType());
      }
      // AI가 설명을 반환하지 않으면 완료로 저장하지 않고 catch에서 실패 처리
      if (!StringUtils.hasText(description)) {
        throw new IllegalStateException("Image analysis returned no description");
      }

      // 최초 분석이면 결과를 description에 저장
      if (firstAnalysis) {
        // 최초 분석 결과만 저장. 기존 description이 있으면 Mapper에서도 덮어쓰지 않음
        // description·COMPLETED 상태·수정 시각을 하나의 UPDATE문으로 함께 변경
        int completed =
            transactionTemplate.execute(
                status ->
                    caseEvidenceDao.completeAnalysis(caseId, evidenceId, description, "COMPLETED"));
        if (completed != 1) {
          // 대상 증빙 한 건이 변경되지 않았다면 결과 저장 실패로 처리
          throw new IllegalStateException("Initial image analysis was not saved");
        }
      }

      // 재분석은 DB를 변경하지 않고 새로운 분석 결과만 호출한 쪽에 반환
      // 최초 분석도 같은 결과 객체로 반환. description은 결과 객체의 summary에 들어감
      // 마지막 null은 오류 코드가 없음을 의미
      return new EvidenceAnalysisResult(
          caseId, evidenceId, AgentResultStatus.COMPLETED, description, null);
    } catch (RuntimeException exception) {
      // AI 호출 또는 결과 저장 중 실패한 경우. 위의 권한 확인·분석 시작 예외는 여기서 처리하지 않음
      if (firstAnalysis) {
        // 최초 분석만 PROCESSING에서 FAILED로 변경. 재분석 실패는 기존 설명·상태를 유지
        transactionTemplate.executeWithoutResult(
            status -> caseEvidenceDao.failAnalysis(caseId, evidenceId, "FAILED"));
      }
      log.warn(
          "증빙 사진 분석 실패. caseId={}, evidenceId={}, exceptionType={}",
          caseId,
          evidenceId,
          exception.getClass().getSimpleName());
      // 예외 원문 대신 한국어 안내와 공개 가능한 오류 코드를 반환
      return failed(caseId, evidenceId, "증빙 사진 분석을 완료하지 못했습니다.", "EVIDENCE_ANALYSIS_FAILED");
    }
  }

  // 실패 결과 객체를 만드는 공통 메서드. 이 메서드 자체는 DB 상태를 변경하지 않음
  private EvidenceAnalysisResult failed(
      long caseId, long evidenceId, String summary, String safeErrorCode) {
    return new EvidenceAnalysisResult(
        caseId, evidenceId, AgentResultStatus.FAILED, summary, safeErrorCode);
  }
}
