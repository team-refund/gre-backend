package com.teamrefund.gre.ai.orchestrator;

import static org.assertj.core.api.Assertions.assertThat;

import com.teamrefund.gre.entity.cases.Case;
import java.util.List;
import org.junit.jupiter.api.Test;

class CaseContextTest {
  @Test
  void mapsExactWholeWonAmounts() {
    var refundCase = new Case();
    refundCase.setPaymentAmount(42_900L);

    assertThat(toContext(refundCase).getPaymentAmountKrw()).isEqualTo(42_900L);
  }

  @Test
  void preservesMissingPaymentAmount() {
    var refundCase = new Case();
    assertThat(toContext(refundCase).getPaymentAmountKrw()).isNull();
  }

  private CaseContext toContext(Case refundCase) {
    return CaseContext.fromCase(refundCase, null, List.of(), List.of(), List.of());
  }
}
