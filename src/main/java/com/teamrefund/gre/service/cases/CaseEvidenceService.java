package com.teamrefund.gre.service.cases;

import com.teamrefund.gre.dao.cases.CaseDao;
import com.teamrefund.gre.dao.cases.CaseEvidenceDao;
import com.teamrefund.gre.dto.query.cases.CaseEvidenceFileResult;
import com.teamrefund.gre.entity.cases.CaseEvidence;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.exception.ErrorCode;
import com.teamrefund.gre.service.auth.ActiveUserService;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

/** 사건 등록 담당 코드에서 사건 ID와 첨부 사진으로 호출하는 증빙 저장 서비스입니다. */
@Service
public class CaseEvidenceService {
  private static final Set<String> IMAGE_TYPES = Set.of("image/jpeg", "image/png");
  private final ActiveUserService activeUserService;
  private final CaseDao caseDao;
  private final CaseEvidenceDao caseEvidenceDao;
  private final long maxFileSize;

  public CaseEvidenceService(
      ActiveUserService activeUserService,
      CaseDao caseDao,
      CaseEvidenceDao caseEvidenceDao,
      @Value("${gre.evidence.max-file-size:10485760}") long maxFileSize) {
    this.activeUserService = activeUserService;
    this.caseDao = caseDao;
    this.caseEvidenceDao = caseEvidenceDao;
    this.maxFileSize = maxFileSize;
  }

  // 본인 사건의 증빙 정보를 확인한 뒤 실제 사진 파일을 조회
  @Transactional(readOnly = true)
  public CaseEvidenceFileResult getFile(String loginId, long caseId, long evidenceId) {
    // 로그인한 활성 사용자의 DB ID를 구하고, 본인 사건인지 확인
    long userId = activeUserService.requireActiveUserId(loginId);
    if (caseDao.findByIdAndUserId(caseId, userId) == null) {
      throw new BusinessException(ErrorCode.CASE_NOT_FOUND);
    }
    // 사건 ID와 증빙 ID로 조회. 증빙이나 이미지 데이터가 없으면 조회 실패
    CaseEvidence evidence = caseEvidenceDao.findByCaseIdAndEvidenceId(caseId, evidenceId);
    if (evidence == null || evidence.getFileData() == null) {
      throw new BusinessException(ErrorCode.CASE_EVIDENCE_NOT_FOUND);
    }
    // DB에 저장된 이미지 바이트를 사진 응답으로 전달
    ByteArrayResource file = new ByteArrayResource(evidence.getFileData());
    CaseEvidenceFileResult result = new CaseEvidenceFileResult();
    result.setFile(file);
    result.setContentType(evidence.getContentType());
    result.setFilename(evidence.getFilename());
    result.setFileSize(evidence.getFileData().length);
    return result;
  }

  // 기존 사건 등록 트랜잭션에서 호출하면 함께 저장. AI 분석은 이 메서드에서 실행하지 않음
  @Transactional
  public List<CaseEvidence> save(String loginId, long caseId, List<MultipartFile> photos) {
    long userId = activeUserService.requireActiveUserId(loginId);
    if (caseDao.findByIdAndUserId(caseId, userId) == null) {
      throw new BusinessException(ErrorCode.CASE_NOT_FOUND);
    }
    if (photos == null || photos.isEmpty()) return List.of(); // 사진이 없으면 종료함

    List<CaseEvidence> saved = new ArrayList<>(); // 저장 성공한 정보를 담을 목록(반환할거)
    for (MultipartFile photo : photos) {
      if (photo == null
          || photo.isEmpty() // 파일이 비었는지
          || photo.getSize() > maxFileSize // 파일이 큰지
          || photo.getContentType() == null // MIME 타입 정보가 없는지
          || !IMAGE_TYPES.contains(photo.getContentType())) { // JPEG나PNG가 아닌지
        throw new BusinessException(ErrorCode.INVALID_REQUEST); // 조건 맞으면 예외처리
      }

      CaseEvidence evidence = new CaseEvidence(); // 사진 한장 정보 넣을 객체
      evidence.setCaseId(caseId); // 어떤 사건인지
      evidence.setEvidenceType("IMAGE"); // 자료유형 이미지로 설정
      evidence.setFilename(photo.getOriginalFilename()); // 사용자가 첨부한 원본 이름
      try {
        // 업로드한 사진을 바이트 배열로 읽어 DB에 저장할 객체에 설정
        evidence.setFileData(photo.getBytes());
      } catch (IOException exception) {
        throw new BusinessException(ErrorCode.CASE_EVIDENCE_SAVE_FAILED);
      }
      evidence.setFileSize(photo.getSize()); // 파일 크기 설정
      evidence.setContentType(photo.getContentType()); // MIME 타입 설정

      // 분석 대기 상태 PENDING으로 설정
      evidence.setCaseEvidencesAnalysisStatus("PENDING");
      // description은 사용자 입력 없이 null로 저장하고 최초 AI 분석 성공 시 한 번만 기록

      // 증빙자료 정보 DB 저장
      int savedRows = caseEvidenceDao.insertEvidence(evidence);

      if (savedRows != 1) { // 행 하나 추가됬는지
        throw new BusinessException(ErrorCode.CASE_EVIDENCE_SAVE_FAILED);
      }

      if (evidence.getId() == null) { // 만든 증빙자료ID가 없는지
        throw new BusinessException(ErrorCode.CASE_EVIDENCE_SAVE_FAILED);
      }
      saved.add(evidence); // 등록된 증빙자료 객체를 결과 목록에 추가
    }
    return saved; // 반환하는거(증빙정보 목록)
  }
}
