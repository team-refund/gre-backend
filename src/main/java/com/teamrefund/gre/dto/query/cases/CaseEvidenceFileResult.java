package com.teamrefund.gre.dto.query.cases;

import lombok.Data;
import org.springframework.core.io.Resource;

/** 사진 응답에 필요한 파일과 메타데이터입니다. HTTP JSON 응답으로 직접 반환하지 않습니다. */
@Data
public class CaseEvidenceFileResult {
  private Resource file;
  private String contentType;
  private String filename;
  private long fileSize;
}
