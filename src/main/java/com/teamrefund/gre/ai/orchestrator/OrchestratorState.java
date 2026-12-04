package com.teamrefund.gre.ai.orchestrator;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.teamrefund.gre.ai.analysis.EvidenceAnalysisResult;
import com.teamrefund.gre.ai.email.EmailDraftResult;
import com.teamrefund.gre.ai.policy.PolicyReviewResult;
import com.teamrefund.gre.ai.relief.ReliefDocumentResult;
import com.teamrefund.gre.ai.review.CaseReviewResult;
import java.util.List;
import lombok.Builder;
import lombok.Data;

/** 하나의 Run에서 사용하는 지휘자 상태입니다. 분석 원문과 이메일 내용은 진행 조회에 직접 노출하지 않습니다. */
@Data
public class OrchestratorState {
  /** 현재 실행 중인 Run의 DB ID입니다. */
  private Long runId;

  /** 이 Run을 시작하게 한 이벤트 종류입니다. */
  private String triggerType;

  /** 사건의 기본 정보와 사실·증빙·메일 참조입니다. */
  private CaseContext caseContext;

  /** 최근 발신 메일 이후 같은 스레드에 저장된 수신 메일이 없는 상태입니다. */
  private boolean awaitingSellerReply;

  private List<Long> unanalyzedPhotoIds = List.of();

  /** Run 안에서 수행한 단계별 진행 정보입니다. */
  private List<AgentStepResult> steps;

  /** 판단에 필요한 추가 사실·증빙입니다. 사용자 질문 생성 여부는 지휘자가 결정합니다. */
  private List<RequiredInformation> missingInformation;

  /** 사건 검토 에이전트가 반환한 구조화 결과입니다. */
  private CaseReviewResult caseReviewResult;

  /** 개별 증빙의 분석 결과 목록입니다. */
  private List<EvidenceAnalysisResult> evidenceAnalysisResults;

  /** 정책 검색과 조항 적용 검토를 통합한 결과입니다. */
  private PolicyReviewResult policyReviewResult;

  /** 이메일 작성 에이전트가 생성한 초안 결과입니다. */
  private EmailDraftResult emailDraftResult;

  /** 피해구제 자료 작성 결과입니다. */
  private ReliefDocumentResult reliefDocumentResult;

  /** 수집한 결과를 바탕으로 지휘자가 내린 판단입니다. */
  private OrchestratorDecision decision;

  public OrchestratorState(
      long runId, String triggerType, CaseContext caseContext, List<AgentStepResult> steps) {
    this(
        runId, triggerType, caseContext, steps, List.of(), null, List.of(), null, null, null, null);
  }

  @Builder(toBuilder = true)
  @JsonCreator
  public OrchestratorState(
      @JsonProperty("runId") Long runId,
      @JsonProperty("triggerType") String triggerType,
      @JsonProperty("caseContext") CaseContext caseContext,
      @JsonProperty("steps") List<AgentStepResult> steps,
      @JsonProperty("missingInformation") List<RequiredInformation> missingInformation,
      @JsonProperty("caseReviewResult") @JsonAlias("caseAnalysisResult")
          CaseReviewResult caseReviewResult,
      @JsonProperty("evidenceAnalysisResults") List<EvidenceAnalysisResult> evidenceAnalysisResults,
      @JsonProperty("policyReviewResult") PolicyReviewResult policyReviewResult,
      @JsonProperty("emailDraftResult") EmailDraftResult emailDraftResult,
      @JsonProperty("reliefDocumentResult") ReliefDocumentResult reliefDocumentResult,
      @JsonProperty("decision") OrchestratorDecision decision) {
    this.runId = runId;
    this.triggerType = triggerType;
    this.caseContext = caseContext;
    this.steps = steps;
    this.missingInformation = missingInformation;
    this.caseReviewResult = caseReviewResult;
    this.evidenceAnalysisResults = evidenceAnalysisResults;
    this.policyReviewResult = policyReviewResult;
    this.emailDraftResult = emailDraftResult;
    this.reliefDocumentResult = reliefDocumentResult;
    this.decision = decision;
  }
}
