package com.teamrefund.gre.service.cases;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.teamrefund.gre.dao.cases.CaseDao;
import com.teamrefund.gre.dao.cases.CaseEvidenceDao;
import com.teamrefund.gre.entity.cases.Case;
import com.teamrefund.gre.entity.cases.CaseEvidence;
import com.teamrefund.gre.exception.BusinessException;
import com.teamrefund.gre.exception.ErrorCode;
import com.teamrefund.gre.service.auth.ActiveUserService;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

class CaseEvidenceServiceTest {
  @TempDir Path directory;
  private final ActiveUserService users = mock(ActiveUserService.class);
  private final CaseDao cases = mock(CaseDao.class);
  private final CaseEvidenceDao evidences = mock(CaseEvidenceDao.class);
  private AnnotationConfigApplicationContext context;
  private CaseEvidenceService storage;
  private TransactionTemplate transaction;
  private final MockMultipartFile photo =
      new MockMultipartFile("file", "photo.png", "image/png", new byte[] {1, 2, 3});

  @BeforeEach
  void setUp() {
    when(users.requireActiveUserId("user")).thenReturn(3L);
    when(cases.findByIdAndUserId(1, 3)).thenReturn(new Case());
    when(evidences.insertEvidence(any()))
        .thenAnswer(
            invocation -> {
              invocation.<CaseEvidence>getArgument(0).setId(2L);
              return 1;
            });
    context = new AnnotationConfigApplicationContext();
    context.register(Config.class);

    context.registerBean(
        CaseEvidenceService.class,
        () -> new CaseEvidenceService(users, cases, evidences, directory.toString(), 1024));
    context.refresh();
    storage = context.getBean(CaseEvidenceService.class);
    transaction = new TransactionTemplate(context.getBean(TestTransactionManager.class));
  }

  @AfterEach
  void closeContext() {
    context.close();
  }

  @Test
  void storesOriginalAndPendingMetadata() throws Exception {
    var saved =
        transaction.execute(
            status -> {
              var result = storage.save("user", 1, List.of(photo));
              return result;
            });
    assertNotNull(saved);
    CaseEvidence evidence = saved.getFirst();
    assertNull(evidence.getDescription());
    assertEquals("PENDING", evidence.getCaseEvidencesAnalysisStatus());
    assertEquals("photo.png", evidence.getOriginalFilename());
    assertArrayEquals(photo.getBytes(), Files.readAllBytes(Path.of(evidence.getFilePath())));
  }

  @Test
  void outerRollbackRemovesOriginal() throws Exception {
    transaction.executeWithoutResult(
        status -> {
          storage.save("user", 1, List.of(photo));
          status.setRollbackOnly();
        });
    assertEquals(0, storedFileCount());
  }

  @Test
  void databaseInsertFailureCleansUpFile() throws Exception {
    doReturn(0).when(evidences).insertEvidence(any());
    assertThrows(BusinessException.class, () -> storage.save("user", 1, List.of(photo)));
    assertEquals(0, storedFileCount());
  }

  @Test
  void noAttachmentsDoesNotInsert() {
    assertTrue(storage.save("user", 1, List.of()).isEmpty());
    verifyNoInteractions(evidences);
  }

  @Test
  void unsupportedAndOversizedAttachmentsAreRejected() {
    var text = new MockMultipartFile("file", "a.txt", "text/plain", new byte[] {1});
    var large = new MockMultipartFile("file", "a.png", "image/png", new byte[1025]);
    assertThrows(BusinessException.class, () -> storage.save("user", 1, List.of(text)));
    assertThrows(BusinessException.class, () -> storage.save("user", 1, List.of(large)));
    verifyNoInteractions(evidences);
  }

  @Test
  void anotherUsersCaseIsRejectedBeforeFileWrite() throws Exception {
    when(cases.findByIdAndUserId(1, 3)).thenReturn(null);
    assertThrows(BusinessException.class, () -> storage.save("user", 1, List.of(photo)));
    assertEquals(0, storedFileCount());
    verifyNoInteractions(evidences);
  }

  @Test
  void returnsStoredPhotoWithMimeTypeAndActualSize() throws Exception {
    Path file = directory.resolve("photo.png");
    byte[] bytes = new byte[] {1, 2, 3};
    Files.write(file, bytes);
    CaseEvidence evidence = new CaseEvidence();
    evidence.setFilePath(file.toString());
    evidence.setOriginalFilename("증빙 사진.png");
    evidence.setContentType("image/png");
    when(evidences.findByCaseIdAndEvidenceId(1, 2)).thenReturn(evidence);

    var result = storage.getFile("user", 1, 2);
    assertEquals("image/png", result.getContentType());
    assertEquals("증빙 사진.png", result.getOriginalFilename());
    assertEquals(bytes.length, result.getFileSize());
    assertArrayEquals(bytes, result.getFile().getContentAsByteArray());
  }

  @Test
  void missingStoredPhotoReturnsNotFound() {
    CaseEvidence evidence = new CaseEvidence();
    evidence.setFilePath(directory.resolve("missing.png").toString());
    evidence.setContentType("image/png");
    when(evidences.findByCaseIdAndEvidenceId(1, 2)).thenReturn(evidence);
    assertEquals(
        ErrorCode.CASE_EVIDENCE_NOT_FOUND,
        assertThrows(BusinessException.class, () -> storage.getFile("user", 1, 2)).getErrorCode());
  }

  @Test
  void cannotReadPhotoFromAnotherUsersCase() {
    when(cases.findByIdAndUserId(1, 3)).thenReturn(null);
    assertEquals(
        ErrorCode.CASE_NOT_FOUND,
        assertThrows(BusinessException.class, () -> storage.getFile("user", 1, 2)).getErrorCode());
    verifyNoInteractions(evidences);
  }

  @Test
  void cannotReadEvidenceOutsideRequestedCase() {
    assertEquals(
        ErrorCode.CASE_EVIDENCE_NOT_FOUND,
        assertThrows(BusinessException.class, () -> storage.getFile("user", 1, 2)).getErrorCode());
    verify(evidences).findByCaseIdAndEvidenceId(1, 2);
  }

  private long storedFileCount() throws Exception {
    try (var paths = Files.walk(directory)) {
      return paths.filter(Files::isRegularFile).count();
    }
  }

  @Configuration
  @EnableTransactionManagement
  static class Config {
    @Bean
    TestTransactionManager transactionManager() {
      return new TestTransactionManager();
    }
  }

  // 실제 트랜잭션 동기화·커밋 이벤트를 검증하되 원격 DB를 변경하지 않는 테스트용 매니저
  static class TestTransactionManager extends AbstractPlatformTransactionManager {
    private final ThreadLocal<Boolean> active = new ThreadLocal<>();

    @Override
    protected Object doGetTransaction() {
      return this;
    }

    @Override
    protected boolean isExistingTransaction(Object tx) {
      return Boolean.TRUE.equals(active.get());
    }

    @Override
    protected void doBegin(Object tx, TransactionDefinition definition) {
      active.set(true);
    }

    @Override
    protected void doCommit(DefaultTransactionStatus status) {}

    @Override
    protected void doRollback(DefaultTransactionStatus status) {}

    @Override
    protected void doCleanupAfterCompletion(Object tx) {
      active.remove();
    }
  }
}
