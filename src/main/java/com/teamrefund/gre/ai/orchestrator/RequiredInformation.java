package com.teamrefund.gre.ai.orchestrator;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import lombok.Data;

/** 지휘자가 사용자에게 요청할 추가 정보입니다. 질문 저장과 상태 변경은 서비스에서 처리합니다. */
@Data
public class RequiredInformation {
  /** 동일한 추가 정보 항목을 구분하는 안정적인 키입니다. */
  private String key;

  /** 사용자에게 보여줄 한국어 질문입니다. */
  private String question;

  /** 응답 입력 유형입니다. TEXT, SELECT, FILE_UPLOAD 중 하나입니다. */
  private String inputType;

  /** 선택형 질문의 값과 표시 문구 목록입니다. */
  private List<InteractionOption> options;

  /** 사용자에게 필수 응답으로 요청할 항목인지 나타냅니다. */
  private boolean required;

  @JsonCreator
  public RequiredInformation(
      @JsonProperty("key") String key,
      @JsonProperty("question") String question,
      @JsonProperty("inputType") String inputType,
      @JsonProperty("options") List<InteractionOption> options,
      @JsonProperty("required") boolean required) {
    this.key = key;
    this.question = question;
    this.inputType = inputType;
    this.options = options;
    this.required = required;
  }

  /** 선택형 질문의 제출 값과 화면 표시 문구입니다. */
  @Data
  public static class InteractionOption {
    /** 선택지 제출에 사용할 값입니다. */
    private String value;

    /** 선택지에 표시할 한국어 문구입니다. */
    private String label;

    @JsonCreator
    public InteractionOption(
        @JsonProperty("value") String value, @JsonProperty("label") String label) {
      this.value = value;
      this.label = label;
    }
  }
}
