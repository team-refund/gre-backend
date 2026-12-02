package com.teamrefund.gre.ai.orchestrator;

import org.springframework.ai.chat.model.ToolContext;

/** 필요한 도구를 호출하고 그 결과를 바탕으로 다음 행동을 판단하는 모델 계약입니다. */
public interface OrchestratorDecisionModel {
  OrchestratorDecision decide(
      OrchestratorState state, String systemPrompt, ToolContext toolContext);
}
