package com.teamrefund.gre.service.orchestrator;

import com.teamrefund.gre.ai.orchestrator.OrchestratorState;
import com.teamrefund.gre.dao.cases.CaseDao;
import com.teamrefund.gre.dao.orchestrator.OrchestratorRunDao;
import com.teamrefund.gre.dao.user.UserDao;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 도구에 전달할 사용자 범위를 Run의 DB 관계에서 구합니다. */
@Service
@RequiredArgsConstructor
public class OrchestratorOwnerService {
  private final CaseDao cases;
  private final UserDao users;
  private final OrchestratorRunDao runs;

  @Transactional(readOnly = true)
  public String requireLoginId(OrchestratorState state) {
    var run = runs.findById(state.getRunId());
    if (run == null || !Objects.equals(run.getCaseId(), state.getCaseContext().getCaseId())) {
      throw new IllegalStateException("Run and case do not match");
    }
    var refundCase = cases.findById(run.getCaseId());
    var user = refundCase == null ? null : users.findById(refundCase.getUserId());
    if (user == null || !"ACTIVE".equals(user.getUsersStatus()) || user.getDeletedAt() != null) {
      throw new IllegalStateException("Run owner is not active");
    }
    return user.getLoginId();
  }
}
