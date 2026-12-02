package com.teamrefund.gre.dto.response.cases;

import java.time.Instant;
import lombok.Data;

@Data
public class CaseEvidenceResponse {
  private long id;
  private long caseId;
  private String evidenceType;
  private String description;
  private String filename;
  private Long fileSize;
  private String contentType;
  private String analysisStatus;
  private Instant createdAt;
  private Instant updatedAt;

  public String getOriginalFilename() {
    return filename;
  }
}
