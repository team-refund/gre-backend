package com.teamrefund.gre.service.cases;

import com.teamrefund.gre.dao.cases.CaseDao;
import com.teamrefund.gre.dao.cases.CaseEvidenceDao;
import com.teamrefund.gre.dto.query.cases.CaseEvidenceFileResult;
import com.teamrefund.gre.entity.cases.CaseEvidence;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.exception.ErrorCode;
import com.teamrefund.gre.service.auth.ActiveUserService;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

/** 사건 등록 담당 코드에서 사건 ID와 첨부 사진으로 호출하는 증빙 저장 서비스입니다. */
@Service
@Slf4j
public class CaseEvidenceService {
  // 허용할 사진 MIME 타입과 서버 저장 확장자를 연결. 업로드 형식 확인과 저장 파일명 생성에 사용
  private static final Map<String, String> IMAGE_EXTENSIONS =
      Map.of("image/jpeg", ".jpg", "image/png", ".png");
  private final ActiveUserService activeUserService;
  private final CaseDao caseDao;
  private final CaseEvidenceDao caseEvidenceDao;
  private final Path storageDirectory;
  private final long maxFileSize;

  public CaseEvidenceService(
      ActiveUserService activeUserService,
      CaseDao caseDao,
      CaseEvidenceDao caseEvidenceDao,
      @Value("${gre.evidence.storage-directory:./uploads/evidences}") String storageDirectory,
      @Value("${gre.evidence.max-file-size:10485760}") long maxFileSize) {
    this.activeUserService = activeUserService;
    this.caseDao = caseDao;
    this.caseEvidenceDao = caseEvidenceDao;
    this.storageDirectory = Path.of(storageDirectory).toAbsolutePath().normalize();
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
    // 사건 ID와 증빙 ID로 파일 정보를 조회. 증빙이나 저장 경로가 없으면 조회 실패
    CaseEvidence evidence = caseEvidenceDao.findByCaseIdAndEvidenceId(caseId, evidenceId);
    if (evidence == null || evidence.getFilePath() == null) {
      throw new BusinessException(ErrorCode.CASE_EVIDENCE_NOT_FOUND);
    }
    // 저장 경로로 사진 파일을 가리키는 객체 생성
    FileSystemResource file = new FileSystemResource(evidence.getFilePath());
    // 폴더가 아닌 실제 파일이고 읽을 수 있는지 확인
    if (!Files.isRegularFile(file.getFile().toPath()) || !file.isReadable()) {
      throw new BusinessException(ErrorCode.CASE_EVIDENCE_NOT_FOUND);
    }
    try {
      // 사진 리소스·MIME 타입·원본 이름·실제 크기를 컨트롤러에 전달
      // 컨트롤러가 사진 응답을 반환하면 Spring이 파일 내용을 읽어 전송
      return new CaseEvidenceFileResult(
          file, evidence.getContentType(), evidence.getOriginalFilename(), file.contentLength());
    } catch (IOException exception) {
      // 파일 크기 조회 중 오류가 발생하면 파일 조회 실패로 처리
      throw new BusinessException(ErrorCode.CASE_EVIDENCE_NOT_FOUND);
    }
  }

  // 기존 사건 등록 트랜잭션에서 호출하면 함께 저장. AI 분석은 이 메서드에서 실행하지 않음
  @Transactional
  public List<CaseEvidence> save(String loginId, long caseId, List<MultipartFile> photos) {
    long userId = activeUserService.requireActiveUserId(loginId);
    if (caseDao.findByIdAndUserId(caseId, userId) == null) {
      throw new BusinessException(ErrorCode.CASE_NOT_FOUND);
    }
    if (photos == null || photos.isEmpty()) return List.of(); // 사진이 없으면 종료함

    List<Path> storedFiles = new ArrayList<>(); // 사진 파일 경로를 기록
    // 파일 시스템은 DB 롤백 대상이 아니므로, 트랜잭션 실패 시 이번에 생성한 파일만 정리
    TransactionSynchronizationManager.registerSynchronization(
        new TransactionSynchronization() { // 트랜잭션 특정 시점에 실행할 동작(삭제)을 정의
          @Override
          public void afterCompletion(int status) {
            // 이하는 트랜젝션 종료 후 실행할 것들(중간에 안되면 전체 무효화)
            if (status == STATUS_ROLLED_BACK) { // 롤백된다면
              for (Path file : storedFiles) { // 기록한 파일들을
                try {
                  Files.deleteIfExists(file); // 하나씩 삭제
                } catch (IOException exception) { // 삭제가 안되면 로그 출력
                  log.warn("증빙 저장 롤백 후 파일 정리에 실패했습니다.");
                }
              }
            }
          }
        });

    List<CaseEvidence> saved = new ArrayList<>(); // 저장 성공한 정보를 담을 목록(반환할거)
    for (MultipartFile photo : photos) {
      if (photo == null
          || photo.isEmpty() // 파일이 비었는지
          || photo.getSize() > maxFileSize // 파일이 큰지
          || photo.getContentType() == null // MIME 타입 정보가 없는지
          || !IMAGE_EXTENSIONS.containsKey(photo.getContentType())) { // JPEG나PNG가 아닌지
        throw new BusinessException(ErrorCode.INVALID_REQUEST); // 조건 맞으면 예외처리
      }

      // 서버에 저장할 파일명과 경로 만들기
      String storedFilename = UUID.randomUUID() + IMAGE_EXTENSIONS.get(photo.getContentType());

      // 저장 경로 만들기
      Path destination = storageDirectory.resolve(Long.toString(caseId)).resolve(storedFilename);

      // 롤백시 삭제해야하므로, 파일 경로 기록
      storedFiles.add(destination);

      // 준비한 경로에 사진 파일을 저장하는거
      try {
        // destination.getParent() 파일 저장할 폴더의 경로. 없으면 만들고, 있으면 사용함
        Files.createDirectories(destination.getParent());

        try (InputStream input = photo.getInputStream()) {
          // 업로드 된 사진 데이터를 읽는 입력 스트림을 엶

          Files.copy(input, destination); // 사진 데이터를 destination 경로의 파일로 복사
        }
      } catch (IOException exception) { // 폴더 생성이나 파일 복사 실패하면 공통예외 던짐
        throw new BusinessException(ErrorCode.CASE_EVIDENCE_SAVE_FAILED);
      } // 이때 트랜젝션 롤백되고, 만들었던 파일들 삭제함

      CaseEvidence evidence = new CaseEvidence(); // 사진 한장 정보 넣을 객체
      evidence.setCaseId(caseId); // 어떤 사건인지
      evidence.setEvidenceType("IMAGE"); // 자료유형 이미지로 설정
      evidence.setOriginalFilename(photo.getOriginalFilename()); // 사용자가 첨부한 원본 이름
      evidence.setStoredFilename(storedFilename); // 서버에서 만든 UUID 파일명
      evidence.setFilePath(destination.toString()); // 저장 경로 설정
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
