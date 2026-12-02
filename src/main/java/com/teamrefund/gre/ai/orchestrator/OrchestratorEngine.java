package com.teamrefund.gre.ai.orchestrator;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.teamrefund.gre.ai.email.EmailDraftResult;
import java.util.List;
import java.util.function.Consumer;
import lombok.Data;

/** DB 트랜잭션 밖에서 Run을 실행하는 계약입니다. 구현체는 재실행에 따른 중복 저장을 방지해야 합니다. */
public interface OrchestratorEngine {
  Result execute(OrchestratorState state, String systemPrompt, Consumer<AgentStepResult> progress);

  /** 기존 Run 완료 서비스에 전달하는 지휘자 실행 결과입니다. */
  @Data
  class Result {
    /** 지휘자가 선택한 다음 행동입니다. */
    private String nextAction;

    /** Run에 기록할 구조화 결과의 JSON 문자열입니다. 저장 전 서비스에서 검증합니다. */
    private String resultData;

    /** 사용자에게 추가로 요청할 질문 목록입니다. */
    private List<RequiredInformation> requiredInformation;

    private EmailDraftResult emailDraft;

    public Result(OrchestratorDecision decision, String resultData) {
      this(decision.getNextAction().name(), resultData, decision.getRequiredInformation());
    }

    public Result(String nextAction, String resultData) {
      this(nextAction, resultData, List.of());
    }

    @JsonCreator
    public Result(
        @JsonProperty("nextAction") String nextAction,
        @JsonProperty("resultData") String resultData,
        @JsonProperty("requiredInformation") List<RequiredInformation> requiredInformation) {
      this.nextAction = nextAction;
      this.resultData = resultData;
      this.requiredInformation = requiredInformation;
    }
  }
}
