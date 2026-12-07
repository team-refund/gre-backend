package com.teamrefund.gre.service.image;

import com.teamrefund.gre.ai.analysis.EvidenceAnalysisRequest;
import com.teamrefund.gre.ai.analysis.EvidenceAnalysisResult;
import com.teamrefund.gre.ai.image.ImageAnalysisAgent;
import com.teamrefund.gre.ai.orchestrator.AgentResultStatus;
import com.teamrefund.gre.ai.orchestrator.AgentStepResult;
import com.teamrefund.gre.dao.cases.CaseEvidenceDao;
import com.teamrefund.gre.dao.orchestrator.OrchestratorRunDao;
import com.teamrefund.gre.entity.cases.CaseEvidence;
import com.teamrefund.gre.exception.AgentException;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.exception.ErrorCode;
import com.teamrefund.gre.exception.OrchestratorFailure;
import com.teamrefund.gre.exception.OrchestratorRunCancelledException;
import com.teamrefund.gre.service.cases.CaseService;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.stream.IntStream;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

/** 증빙 사진을 분석하고, 최초 설명과 현재 분석 상태를 DB에 저장합니다. */
@Service
@Slf4j
public class ImageAnalysisService {
  private final Object[] photoLocks =
      IntStream.range(0, 64).mapToObj(index -> new Object()).toArray();
  // 본인 사건인지 확인하고 증빙자료를 가져오는 서비스
  private final CaseService caseService;
  // 분석 상태와 최초 사진 설명을 DB에 저장하는 DAO
  private final CaseEvidenceDao caseEvidenceDao;
  private final OrchestratorRunDao orchestratorRuns;
  // 사진을 AI에 보내고 설명을 받는 Agent
  private final ImageAnalysisAgent imageAnalysisAgent;
  // DB 변경 작업을 실행하고, 성공하면 커밋하는 객체
  private final TransactionTemplate transactionTemplate;

  public ImageAnalysisService(
      CaseService caseService,
      CaseEvidenceDao caseEvidenceDao,
      OrchestratorRunDao orchestratorRuns,
      ImageAnalysisAgent imageAnalysisAgent,
      PlatformTransactionManager transactionManager) {
    this.caseService = caseService;
    this.caseEvidenceDao = caseEvidenceDao;
    this.orchestratorRuns = orchestratorRuns;
    this.imageAnalysisAgent = imageAnalysisAgent;
    this.transactionTemplate = new TransactionTemplate(transactionManager);
  }

  // 요청에 담긴 증빙자료를 하나씩 분석하고 결과 목록을 반환
  // loginId는 서버에서 확인한 로그인 ID
  public static List<Long> requireEvidenceIds(EvidenceAnalysisRequest request) {
    if (request == null || request.getEvidenceIds() == null || request.getEvidenceIds().isEmpty()) {
      throw AgentException.invalidInput("evidenceIds", "REQUIRED");
    }
    var evidenceIds = request.getEvidenceIds();
    for (Long evidenceId : evidenceIds) {
      if (evidenceId == null || evidenceId <= 0) {
        throw AgentException.invalidInput("evidenceIds", "POSITIVE_IDS_REQUIRED");
      }
    }
    return evidenceIds;
  }

  public List<EvidenceAnalysisResult> analyze(String loginId, EvidenceAnalysisRequest request) {
    return analyze(loginId, request, () -> {}, step -> {});
  }

  public List<EvidenceAnalysisResult> analyze(
      String loginId,
      EvidenceAnalysisRequest request,
      Runnable checkCancellation,
      Consumer<AgentStepResult> progress) {
    // 필요한 정보가 있는지, 요청 안의 두 사건 번호가 같은지 확인
    if (request == null) {
      throw AgentException.invalidInput("request", "REQUIRED");
    }
    if (request.getExecutionContext() == null
        || request.getExecutionContext().getCaseId() == null) {
      throw AgentException.invalidInput("executionContext.caseId", "REQUIRED");
    }
    if (request.getCaseContext() == null
        || !Objects.equals(
            request.getExecutionContext().getCaseId(), request.getCaseContext().getCaseId())) {
      throw AgentException.invalidInput("caseContext.caseId", "CASE_MISMATCH");
    }
    var evidenceIds = requireEvidenceIds(request);
    long caseId = request.getExecutionContext().getCaseId();
    var runId = request.getExecutionContext().getRunId();
    var allowedIds = request.getCaseContext().getEvidenceIds();
    // 전체 요청의 증빙 범위를 확인한 뒤에만 분석을 시작합니다.
    for (long evidenceId : evidenceIds) {
      if (allowedIds == null || !allowedIds.contains(evidenceId)) {
        throw new BusinessException(ErrorCode.FORBIDDEN);
      }
    }
    List<EvidenceAnalysisResult> results = new ArrayList<>();
    log.info("증빙 사진 분석 요청. runId={}, caseId={}, photoCount={}", runId, caseId, evidenceIds.size());
    for (long evidenceId : evidenceIds) {
      checkCancellation.run();
      var stepId = "image-analysis-" + evidenceId;
      var photoProgress = "%d번째 사진(이번 요청 총 %d장)".formatted(results.size() + 1, evidenceIds.size());
      long startedAt = System.nanoTime();
      EvidenceAnalysisResult result;
      synchronized (photoLocks[Math.floorMod(evidenceId, photoLocks.length)]) {
        checkCancellation.run();
        var evidence = caseService.getEvidence(loginId, caseId, evidenceId);
        progress.accept(
            new AgentStepResult(
                stepId,
                "orchestrator",
                "EVIDENCE_ANALYSIS",
                "증빙 사진 분석",
                "PROCESSING",
                photoProgress + "에서 손상이나 표시 등 눈으로 확인할 수 있는 내용을 분석하고 있습니다.",
                null));
        log.info("증빙 사진 모델 분석 시작. runId={}, caseId={}, evidenceId={}", runId, caseId, evidenceId);
        result = analyzeEvidence(evidence, caseId, evidenceId, runId, checkCancellation);
      }
      log.info(
          "증빙 사진 모델 분석 결과. runId={}, caseId={}, evidenceId={}, status={}, errorCode={}, elapsedMs={}",
          runId,
          caseId,
          evidenceId,
          result.getStatus(),
          result.getSafeErrorCode(),
          (System.nanoTime() - startedAt) / 1_000_000);
      checkCancellation.run();
      results.add(result);
      progress.accept(
          new AgentStepResult(
              stepId,
              "orchestrator",
              "EVIDENCE_ANALYSIS",
              "증빙 사진 분석",
              result.getStatus().name(),
              result.getStatus() == AgentResultStatus.COMPLETED
                  ? photoProgress + "에서 확인한 내용을 사건 검토 자료에 추가했습니다."
                  : result.getSummary(),
              result.getSafeErrorCode()));
    }
    return results;
  }

  // 증빙자료 한 건을 분석. DB 변경은 짧게 처리하고 AI 응답은 트랜잭션 밖에서 기다림
  private EvidenceAnalysisResult analyzeEvidence(
      CaseEvidence evidence, long caseId, long evidenceId, Long runId, Runnable checkCancellation) {
    var contentType = evidence.getContentType();
    if (!"image/jpeg".equalsIgnoreCase(contentType) && !"image/png".equalsIgnoreCase(contentType)) {
      return failed(caseId, evidenceId, "지원하지 않는 증빙 사진 형식입니다.", "INVALID_IMAGE_FORMAT");
    }
    // 기존 설명이 없거나 공백뿐이면 최초 분석
    boolean firstAnalysis = !StringUtils.hasText(evidence.getDescription());

    // 최초 분석과 재분석 모두 DB 상태를 분석 중(PROCESSING)으로 변경
    int started =
        transactionTemplate.execute(
            status -> {
              lockProcessingRun(runId);
              return caseEvidenceDao.startAnalysis(caseId, evidenceId, "PROCESSING");
            });
    // 한 건을 변경하지 못하면 분석하지 않고 실패 결과를 반환. 이미 분석 중인 경우도 해당
    if (started != 1) {
      return failed(caseId, evidenceId, "증빙 사진 분석을 시작할 수 없습니다.", "EVIDENCE_ANALYSIS_NOT_STARTED");
    }

    boolean saving = false;
    try {
      checkCancellation.run();
      // DB에서 가져온 사진 데이터와 MIME 타입을 AI에 보내 설명을 받음
      String description =
          imageAnalysisAgent.analyze(evidence.getFileData(), evidence.getContentType());
      checkCancellation.run();
      // 설명이 비어 있으면 아래 catch로 이동해 실패 처리
      if (!StringUtils.hasText(description)) {
        throw new IllegalStateException("Image analysis returned no description");
      }

      saving = true;
      int completed =
          transactionTemplate.execute(
              status -> {
                // Run 취소와 사진 결과 저장이 같은 Run 행을 기준으로 직렬화됩니다.
                lockProcessingRun(runId);
                checkCancellation.run();
                return firstAnalysis
                    ? caseEvidenceDao.completeAnalysis(caseId, evidenceId, description, "COMPLETED")
                    : caseEvidenceDao.completeReanalysis(caseId, evidenceId, "COMPLETED");
              });
      if (completed != 1) {
        // 한 건을 변경하지 못했으면 완료 처리 실패
        throw new IllegalStateException("Image analysis completion was not saved");
      }

      // 이번에 분석한 설명을 결과의 summary에 넣어 반환
      // 재분석의 새 설명은 반환만 하며, DB의 최초 설명은 유지. null은 오류 코드 없음
      return new EvidenceAnalysisResult(
          caseId, evidenceId, AgentResultStatus.COMPLETED, description, null);
    } catch (OrchestratorRunCancelledException exception) {
      transactionTemplate.executeWithoutResult(
          status ->
              caseEvidenceDao.failAnalysis(
                  caseId, evidenceId, firstAnalysis ? "PENDING" : "COMPLETED"));
      throw exception;
    } catch (RuntimeException exception) {
      // AI 호출이나 완료 처리가 실패하면 DB 상태를 FAILED로 변경. 기존 설명은 유지
      // try문 위에서 발생한 권한 확인·분석 시작 오류는 이 catch에서 처리하지 않음
      transactionTemplate.executeWithoutResult(
          status -> caseEvidenceDao.failAnalysis(caseId, evidenceId, "FAILED"));
      log.warn(
          "증빙 사진 분석 실패. caseId={}, evidenceId={}, exceptionType={}",
          caseId,
          evidenceId,
          exception.getClass().getSimpleName());
      // 호출한 쪽에 실패 안내와 오류 코드를 전달
      var code =
          !saving
                  && OrchestratorFailure.AI_REQUEST_FAILED.equals(
                      OrchestratorFailure.classify(exception, null))
              ? OrchestratorFailure.AI_REQUEST_FAILED
              : "EVIDENCE_ANALYSIS_FAILED";
      return failed(caseId, evidenceId, "증빙 사진 분석을 완료하지 못했습니다.", code);
    }
  }

  /** 사진 상태를 갱신하는 트랜잭션에서 Run 취소와 직렬화합니다. */
  private void lockProcessingRun(Long runId) {
    if (runId == null) {
      return;
    }
    var run = orchestratorRuns.lockById(runId);
    if (run == null) {
      throw new OrchestratorRunCancelledException(runId, "MISSING");
    }
    if (!"PROCESSING".equals(run.getOrchestratorRunsStatus())) {
      throw new OrchestratorRunCancelledException(runId, run.getOrchestratorRunsStatus());
    }
  }

  // 실패 결과 객체를 만들어 반환. 여기서는 DB를 변경하지 않음
  private EvidenceAnalysisResult failed(
      long caseId, long evidenceId, String summary, String safeErrorCode) {
    return new EvidenceAnalysisResult(
        caseId, evidenceId, AgentResultStatus.FAILED, summary, safeErrorCode);
  }
}
