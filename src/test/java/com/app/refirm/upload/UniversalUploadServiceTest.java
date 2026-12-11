package com.app.refirm.upload;

import com.app.refirm.upload.entity.UploadSession;
import com.app.refirm.upload.exception.UploadSessionNotFoundException;
import com.app.refirm.upload.exception.UploadStateException;
import com.app.refirm.upload.exception.UploadValidationException;
import com.app.refirm.upload.model.ConfirmUploadCommand;
import com.app.refirm.upload.model.InitiateUploadCommand;
import com.app.refirm.upload.model.UploadInitiationResult;
import com.app.refirm.upload.model.UploadResult;
import com.app.refirm.upload.model.UploadSessionStatus;
import com.app.refirm.upload.policy.DefaultUploadPolicy;
import com.app.refirm.upload.policy.UploadPolicy;
import com.app.refirm.upload.repository.UploadSessionRepository;
import com.app.refirm.upload.service.DefaultUniversalUploadService;
import com.app.refirm.upload.validation.BasicFileValidator;
import com.app.refirm.upload.validation.ContentTypeMagicBytesValidator;
import com.app.refirm.upload.validation.DocxFileValidator;
import com.app.refirm.upload.validation.PdfFileValidator;
import com.app.refirm.upload.validation.UploadValidationPipeline;
import com.app.refirm.upload.validation.ValidationErrorCode;
import com.app.refirm.workspace.service.DocumentStorageException;
import com.app.refirm.workspace.service.DocumentStorageKeys;
import com.app.refirm.workspace.service.DocumentUploadPolicy;
import com.app.refirm.workspace.service.StorageObjectNotFoundException;
import com.app.refirm.workspace.service.WorkspaceStoragePort;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class UniversalUploadServiceTest {

    private static final long MAX_BYTES = 1024L * 1024L;
    private static final String USER_1 = "user_clerk_1";
    private static final String USER_2 = "user_clerk_2";

    private UploadSessionRepository sessionRepository;
    private WorkspaceStoragePort storagePort;
    private UploadPolicy uploadPolicy;
    private UploadValidationPipeline validationPipeline;
    private DefaultUniversalUploadService service;
    private Map<UUID, UploadSession> sessions;

    @BeforeEach
    void setUp() {
        sessionRepository = mock(UploadSessionRepository.class);
        storagePort = mock(WorkspaceStoragePort.class);
        uploadPolicy = new DefaultUploadPolicy(MAX_BYTES, 900L, 1800L);
        validationPipeline = new UploadValidationPipeline(List.of(
                new BasicFileValidator(uploadPolicy),
                new ContentTypeMagicBytesValidator(),
                new PdfFileValidator(),
                new DocxFileValidator()
        ));
        service = new DefaultUniversalUploadService(
                sessionRepository, storagePort, uploadPolicy, validationPipeline, null
        );
        sessions = new ConcurrentHashMap<>();

        when(storagePort.isConfigured()).thenReturn(true);
        when(storagePort.generatePresignedPutUrl(anyString(), anyString(), anyLong(), any(Duration.class)))
                .thenAnswer(inv -> new WorkspaceStoragePort.PresignedUpload(
                        "https://s3.example.com/" + inv.getArgument(0),
                        Map.of("Content-Type", inv.getArgument(1), "Content-Length", String.valueOf((Long) inv.getArgument(2))),
                        900L
                ));

        when(sessionRepository.save(any(UploadSession.class))).thenAnswer(inv -> {
            UploadSession s = inv.getArgument(0);
            sessions.put(s.getUploadSessionId(), s);
            return s;
        });
        when(sessionRepository.findByUploadSessionIdAndClerkUserId(any(UUID.class), anyString()))
                .thenAnswer(inv -> {
                    UUID id = inv.getArgument(0);
                    String userId = inv.getArgument(1);
                    UploadSession s = sessions.get(id);
                    return (s != null && userId.equals(s.getClerkUserId())) ? Optional.of(s) : Optional.empty();
                });
    }

    @Test
    @DisplayName("Happy path: initiates staging upload, validates real PDF, promotes via CopyObject, and cleans up staging")
    void happyPathValidPdf() throws Exception {
        byte[] pdfBytes = createValidPdfBytes();
        String permanentKey = DocumentStorageKeys.userDocumentOriginalKey(USER_1, UUID.randomUUID());

        UploadInitiationResult init = service.initiate(new InitiateUploadCommand(
                USER_1, "contract.pdf", "application/pdf", (long) pdfBytes.length
        ));

        assertTrue(DocumentStorageKeys.isStagingRawKey(init.stagingKey()));
        assertTrue(init.stagingKey().startsWith("staging/" + USER_1 + "/"));
        assertEquals(String.valueOf(pdfBytes.length), init.requiredHeaders().get("Content-Length"));

        when(storagePort.headObject(init.stagingKey()))
                .thenReturn(new WorkspaceStoragePort.StoredObjectHead(pdfBytes.length, "application/pdf", "\"etag-1\""));
        when(storagePort.downloadBytes(init.stagingKey())).thenReturn(pdfBytes);

        UploadResult result = service.confirmUpload(new ConfirmUploadCommand(
                USER_1, init.uploadSessionId(), permanentKey
        ));

        assertEquals(init.uploadSessionId(), result.uploadSessionId());
        assertEquals(permanentKey, result.permanentObjectKey());
        assertEquals(pdfBytes.length, result.contentLength());
        assertEquals("application/pdf", result.contentType());
        assertEquals("\"etag-1\"", result.eTag());

        verify(storagePort).copyObject(init.stagingKey(), permanentKey);
        verify(storagePort).deleteObject(init.stagingKey());
        assertEquals(UploadSessionStatus.PROMOTED, sessions.get(init.uploadSessionId()).getStatus());
    }

    @Test
    @DisplayName("Happy path: validates real DOCX archive and promotes to permanent key")
    void happyPathValidDocx() throws Exception {
        byte[] docxBytes = createValidDocxBytes();
        String mime = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
        String permanentKey = DocumentStorageKeys.userDocumentOriginalKey(USER_1, UUID.randomUUID());

        UploadInitiationResult init = service.initiate(new InitiateUploadCommand(
                USER_1, "draft.docx", mime, (long) docxBytes.length
        ));

        when(storagePort.headObject(init.stagingKey()))
                .thenReturn(new WorkspaceStoragePort.StoredObjectHead(docxBytes.length, mime, "\"etag-docx\""));
        when(storagePort.downloadBytes(init.stagingKey())).thenReturn(docxBytes);

        UploadResult result = service.confirmUpload(new ConfirmUploadCommand(
                USER_1, init.uploadSessionId(), permanentKey
        ));

        assertEquals(permanentKey, result.permanentObjectKey());
        verify(storagePort).copyObject(init.stagingKey(), permanentKey);
        verify(storagePort).deleteObject(init.stagingKey());
    }

    @Test
    @DisplayName("Rejects empty (0-byte) S3 object, deletes staging, and never promotes")
    void rejectsEmptyFile() {
        String permanentKey = DocumentStorageKeys.userDocumentOriginalKey(USER_1, UUID.randomUUID());
        UploadInitiationResult init = service.initiate(new InitiateUploadCommand(
                USER_1, "empty.pdf", "application/pdf", 100L
        ));

        when(storagePort.headObject(init.stagingKey()))
                .thenReturn(new WorkspaceStoragePort.StoredObjectHead(0L, "application/pdf", "\"e0\""));

        UploadValidationException ex = assertThrows(UploadValidationException.class,
                () -> service.confirmUpload(new ConfirmUploadCommand(USER_1, init.uploadSessionId(), permanentKey)));

        assertEquals(ValidationErrorCode.EMPTY_FILE, ex.getErrorCode());
        verify(storagePort, never()).copyObject(anyString(), anyString());
        verify(storagePort).deleteObject(init.stagingKey());
        assertEquals(UploadSessionStatus.REJECTED, sessions.get(init.uploadSessionId()).getStatus());
    }

    @Test
    @DisplayName("Rejects oversized S3 object exceeding policy limit before downloading bytes")
    void rejectsOversizedFile() {
        String permanentKey = DocumentStorageKeys.userDocumentOriginalKey(USER_1, UUID.randomUUID());
        UploadInitiationResult init = service.initiate(new InitiateUploadCommand(
                USER_1, "big.pdf", "application/pdf", 100L
        ));

        when(storagePort.headObject(init.stagingKey()))
                .thenReturn(new WorkspaceStoragePort.StoredObjectHead(MAX_BYTES + 1L, "application/pdf", "\"e-big\""));

        UploadValidationException ex = assertThrows(UploadValidationException.class,
                () -> service.confirmUpload(new ConfirmUploadCommand(USER_1, init.uploadSessionId(), permanentKey)));

        assertEquals(ValidationErrorCode.FILE_TOO_LARGE, ex.getErrorCode());
        verify(storagePort, never()).downloadBytes(anyString());
        verify(storagePort, never()).copyObject(anyString(), anyString());
        verify(storagePort).deleteObject(init.stagingKey());
    }

    @Test
    @DisplayName("Rejects size mismatch when actual S3 object length differs from expected length")
    void rejectsSizeMismatch() {
        String permanentKey = DocumentStorageKeys.userDocumentOriginalKey(USER_1, UUID.randomUUID());
        UploadInitiationResult init = service.initiate(new InitiateUploadCommand(
                USER_1, "doc.pdf", "application/pdf", 500L
        ));

        when(storagePort.headObject(init.stagingKey()))
                .thenReturn(new WorkspaceStoragePort.StoredObjectHead(499L, "application/pdf", "\"e-mm\""));

        UploadValidationException ex = assertThrows(UploadValidationException.class,
                () -> service.confirmUpload(new ConfirmUploadCommand(USER_1, init.uploadSessionId(), permanentKey)));

        assertEquals(ValidationErrorCode.SIZE_MISMATCH, ex.getErrorCode());
        verify(storagePort, never()).copyObject(anyString(), anyString());
        verify(storagePort).deleteObject(init.stagingKey());
    }

    @Test
    @DisplayName("Rejects MIME mismatch when S3 object Content-Type does not match claimed PDF type")
    void rejectsMimeMismatch() throws Exception {
        byte[] pdfBytes = createValidPdfBytes();
        String permanentKey = DocumentStorageKeys.userDocumentOriginalKey(USER_1, UUID.randomUUID());
        UploadInitiationResult init = service.initiate(new InitiateUploadCommand(
                USER_1, "doc.pdf", "application/pdf", (long) pdfBytes.length
        ));

        when(storagePort.headObject(init.stagingKey()))
                .thenReturn(new WorkspaceStoragePort.StoredObjectHead(pdfBytes.length, "image/png", "\"e-mime\""));
        when(storagePort.downloadBytes(init.stagingKey())).thenReturn(pdfBytes);

        UploadValidationException ex = assertThrows(UploadValidationException.class,
                () -> service.confirmUpload(new ConfirmUploadCommand(USER_1, init.uploadSessionId(), permanentKey)));

        assertEquals(ValidationErrorCode.CONTENT_TYPE_MISMATCH, ex.getErrorCode());
        verify(storagePort, never()).copyObject(anyString(), anyString());
        verify(storagePort).deleteObject(init.stagingKey());
    }

    @Test
    @DisplayName("Rejects fake extension / invalid magic bytes (EXE renamed to .pdf)")
    void rejectsInvalidMagicBytes() {
        byte[] exeBytes = "MZ\u0090\u0000fake-executable-content".getBytes(StandardCharsets.ISO_8859_1);
        String permanentKey = DocumentStorageKeys.userDocumentOriginalKey(USER_1, UUID.randomUUID());
        UploadInitiationResult init = service.initiate(new InitiateUploadCommand(
                USER_1, "malware.pdf", "application/pdf", (long) exeBytes.length
        ));

        when(storagePort.headObject(init.stagingKey()))
                .thenReturn(new WorkspaceStoragePort.StoredObjectHead(exeBytes.length, "application/pdf", "\"e-exe\""));
        when(storagePort.downloadBytes(init.stagingKey())).thenReturn(exeBytes);

        UploadValidationException ex = assertThrows(UploadValidationException.class,
                () -> service.confirmUpload(new ConfirmUploadCommand(USER_1, init.uploadSessionId(), permanentKey)));

        assertEquals(ValidationErrorCode.INVALID_FILE_SIGNATURE, ex.getErrorCode());
        verify(storagePort, never()).copyObject(anyString(), anyString());
        verify(storagePort).deleteObject(init.stagingKey());
    }

    @Test
    @DisplayName("Rejects corrupted PDF with %PDF- header but invalid structure")
    void rejectsCorruptedPdf() {
        byte[] corruptPdf = "%PDF-1.4\ncorrupt body without valid xref or eof".getBytes(StandardCharsets.US_ASCII);
        String permanentKey = DocumentStorageKeys.userDocumentOriginalKey(USER_1, UUID.randomUUID());
        UploadInitiationResult init = service.initiate(new InitiateUploadCommand(
                USER_1, "broken.pdf", "application/pdf", (long) corruptPdf.length
        ));

        when(storagePort.headObject(init.stagingKey()))
                .thenReturn(new WorkspaceStoragePort.StoredObjectHead(corruptPdf.length, "application/pdf", "\"e-corrupt\""));
        when(storagePort.downloadBytes(init.stagingKey())).thenReturn(corruptPdf);

        UploadValidationException ex = assertThrows(UploadValidationException.class,
                () -> service.confirmUpload(new ConfirmUploadCommand(USER_1, init.uploadSessionId(), permanentKey)));

        assertEquals(ValidationErrorCode.CORRUPTED_FILE, ex.getErrorCode());
        verify(storagePort, never()).copyObject(anyString(), anyString());
        verify(storagePort).deleteObject(init.stagingKey());
    }

    @Test
    @DisplayName("Rejects password-protected / encrypted PDF")
    void rejectsPasswordProtectedPdf() throws Exception {
        byte[] encryptedPdf = createEncryptedPdfBytes("secret123");
        String permanentKey = DocumentStorageKeys.userDocumentOriginalKey(USER_1, UUID.randomUUID());
        UploadInitiationResult init = service.initiate(new InitiateUploadCommand(
                USER_1, "locked.pdf", "application/pdf", (long) encryptedPdf.length
        ));

        when(storagePort.headObject(init.stagingKey()))
                .thenReturn(new WorkspaceStoragePort.StoredObjectHead(encryptedPdf.length, "application/pdf", "\"e-enc\""));
        when(storagePort.downloadBytes(init.stagingKey())).thenReturn(encryptedPdf);

        UploadValidationException ex = assertThrows(UploadValidationException.class,
                () -> service.confirmUpload(new ConfirmUploadCommand(USER_1, init.uploadSessionId(), permanentKey)));

        assertEquals(ValidationErrorCode.PASSWORD_PROTECTED_FILE, ex.getErrorCode());
        verify(storagePort, never()).copyObject(anyString(), anyString());
        verify(storagePort).deleteObject(init.stagingKey());
    }

    @Test
    @DisplayName("Rejects unsupported file type at initiation")
    void rejectsUnsupportedFileType() {
        assertThrows(ResponseStatusException.class, () -> service.initiate(
                new InitiateUploadCommand(USER_1, "payload.exe", "application/x-msdownload", 128L)
        ));
    }

    @Test
    @DisplayName("Fails when S3 staging object is missing on confirm")
    void failsWhenStagingObjectMissing() {
        String permanentKey = DocumentStorageKeys.userDocumentOriginalKey(USER_1, UUID.randomUUID());
        UploadInitiationResult init = service.initiate(new InitiateUploadCommand(
                USER_1, "missing.pdf", "application/pdf", 128L
        ));

        when(storagePort.headObject(init.stagingKey()))
                .thenThrow(new StorageObjectNotFoundException("Missing"));

        assertThrows(StorageObjectNotFoundException.class,
                () -> service.confirmUpload(new ConfirmUploadCommand(USER_1, init.uploadSessionId(), permanentKey)));
        verify(storagePort, never()).copyObject(anyString(), anyString());
    }

    @Test
    @DisplayName("Marks session FAILED and does not delete permanent key when CopyObject fails")
    void handlesCopyObjectFailure() throws Exception {
        byte[] pdfBytes = createValidPdfBytes();
        String permanentKey = DocumentStorageKeys.userDocumentOriginalKey(USER_1, UUID.randomUUID());
        UploadInitiationResult init = service.initiate(new InitiateUploadCommand(
                USER_1, "valid.pdf", "application/pdf", (long) pdfBytes.length
        ));

        when(storagePort.headObject(init.stagingKey()))
                .thenReturn(new WorkspaceStoragePort.StoredObjectHead(pdfBytes.length, "application/pdf", "\"e1\""));
        when(storagePort.downloadBytes(init.stagingKey())).thenReturn(pdfBytes);
        doThrow(new DocumentStorageException("S3 copy error")).when(storagePort).copyObject(init.stagingKey(), permanentKey);

        assertThrows(DocumentStorageException.class,
                () -> service.confirmUpload(new ConfirmUploadCommand(USER_1, init.uploadSessionId(), permanentKey)));

        assertEquals(UploadSessionStatus.FAILED, sessions.get(init.uploadSessionId()).getStatus());
        verify(storagePort, never()).deleteObject(permanentKey);
    }

    @Test
    @DisplayName("Keeps upload PROMOTED and marks stagingCleanupPending when staging delete fails after copy")
    void succeedsWhenStagingCleanupFails() throws Exception {
        byte[] pdfBytes = createValidPdfBytes();
        String permanentKey = DocumentStorageKeys.userDocumentOriginalKey(USER_1, UUID.randomUUID());
        UploadInitiationResult init = service.initiate(new InitiateUploadCommand(
                USER_1, "valid.pdf", "application/pdf", (long) pdfBytes.length
        ));

        when(storagePort.headObject(init.stagingKey()))
                .thenReturn(new WorkspaceStoragePort.StoredObjectHead(pdfBytes.length, "application/pdf", "\"e-clean\""));
        when(storagePort.downloadBytes(init.stagingKey())).thenReturn(pdfBytes);
        doThrow(new DocumentStorageException("Transient delete failure")).when(storagePort).deleteObject(init.stagingKey());

        UploadResult result = service.confirmUpload(new ConfirmUploadCommand(
                USER_1, init.uploadSessionId(), permanentKey
        ));

        assertEquals(permanentKey, result.permanentObjectKey());
        UploadSession saved = sessions.get(init.uploadSessionId());
        assertEquals(UploadSessionStatus.PROMOTED, saved.getStatus());
        assertTrue(saved.isStagingCleanupPending());
    }

    @Test
    @DisplayName("Confirmation is idempotent: repeated confirm returns same UploadResult without re-copying")
    void idempotentConfirmation() throws Exception {
        byte[] pdfBytes = createValidPdfBytes();
        String permanentKey = DocumentStorageKeys.userDocumentOriginalKey(USER_1, UUID.randomUUID());
        UploadInitiationResult init = service.initiate(new InitiateUploadCommand(
                USER_1, "idempotent.pdf", "application/pdf", (long) pdfBytes.length
        ));

        when(storagePort.headObject(init.stagingKey()))
                .thenReturn(new WorkspaceStoragePort.StoredObjectHead(pdfBytes.length, "application/pdf", "\"e-idem\""));
        when(storagePort.downloadBytes(init.stagingKey())).thenReturn(pdfBytes);

        UploadResult first = service.confirmUpload(new ConfirmUploadCommand(
                USER_1, init.uploadSessionId(), permanentKey
        ));
        UploadResult second = service.confirmUpload(new ConfirmUploadCommand(
                USER_1, init.uploadSessionId(), permanentKey
        ));

        assertEquals(first, second);
        verify(storagePort, times(1)).copyObject(init.stagingKey(), permanentKey);
        verify(storagePort, times(1)).headObject(init.stagingKey());
    }

    @Test
    @DisplayName("Accepts valid PNG image and structured text/JSON while rejecting audio/video payloads")
    void supportsImagesAndStructuredTextAndRejectsAudioVideo() {
        byte[] pngBytes = new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x00, 0x00, 0x0D};
        String pngKey = DocumentStorageKeys.userDocumentOriginalKey(USER_1, UUID.randomUUID());
        UploadInitiationResult pngInit = service.initiate(new InitiateUploadCommand(
                USER_1, "scan.png", "image/png", (long) pngBytes.length
        ));
        when(storagePort.headObject(pngInit.stagingKey()))
                .thenReturn(new WorkspaceStoragePort.StoredObjectHead(pngBytes.length, "image/png", "\"e-png\""));
        when(storagePort.downloadBytes(pngInit.stagingKey())).thenReturn(pngBytes);
        assertEquals(pngKey, service.confirmUpload(new ConfirmUploadCommand(
                USER_1, pngInit.uploadSessionId(), pngKey
        )).permanentObjectKey());

        byte[] jsonBytes = "{\"case\":\"123\"}".getBytes(StandardCharsets.UTF_8);
        String jsonKey = DocumentStorageKeys.userDocumentOriginalKey(USER_1, UUID.randomUUID());
        UploadInitiationResult jsonInit = service.initiate(new InitiateUploadCommand(
                USER_1, "metadata.json", "application/json", (long) jsonBytes.length
        ));
        when(storagePort.headObject(jsonInit.stagingKey()))
                .thenReturn(new WorkspaceStoragePort.StoredObjectHead(jsonBytes.length, "application/json", "\"e-json\""));
        when(storagePort.downloadBytes(jsonInit.stagingKey())).thenReturn(jsonBytes);
        assertEquals(jsonKey, service.confirmUpload(new ConfirmUploadCommand(
                USER_1, jsonInit.uploadSessionId(), jsonKey
        )).permanentObjectKey());

        // Reject MP3 / MP4 at initiation and spoofed MP3/MP4 disguised as .pdf
        assertThrows(ResponseStatusException.class, () -> service.initiate(
                new InitiateUploadCommand(USER_1, "audio.mp3", "audio/mpeg", 128L)
        ));
        assertThrows(ResponseStatusException.class, () -> service.initiate(
                new InitiateUploadCommand(USER_1, "video.mp4", "video/mp4", 128L)
        ));

        byte[] mp3Disguised = new byte[]{'I', 'D', '3', 0x03, 0x00, 0x00, 0x00, 0x00, 0x00, 0x10};
        UploadInitiationResult spoofInit = service.initiate(new InitiateUploadCommand(
                USER_1, "audio.pdf", "application/pdf", (long) mp3Disguised.length
        ));
        when(storagePort.headObject(spoofInit.stagingKey()))
                .thenReturn(new WorkspaceStoragePort.StoredObjectHead(mp3Disguised.length, "application/pdf", "\"e-mp3\""));
        when(storagePort.downloadBytes(spoofInit.stagingKey())).thenReturn(mp3Disguised);
        UploadValidationException ex = assertThrows(UploadValidationException.class, () -> service.confirmUpload(
                new ConfirmUploadCommand(USER_1, spoofInit.uploadSessionId(),
                        DocumentStorageKeys.userDocumentOriginalKey(USER_1, UUID.randomUUID()))
        ));
        assertEquals(ValidationErrorCode.INVALID_FILE_SIGNATURE, ex.getErrorCode());
    }

    @Test
    @DisplayName("Accepts legal images, text formats, and XLSX while rejecting media, executables, archives, and disguised binaries")
    void legalWhitelistAndDisguisedBinaryRejection() throws Exception {
        // Accepted images: JPEG, WEBP, TIFF
        assertAcceptedUpload("photo.jpg", "image/jpeg",
                new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0x00, 0x10});
        assertAcceptedUpload("evidence.webp", "image/webp",
                new byte[]{'R', 'I', 'F', 'F', 0x24, 0x00, 0x00, 0x00, 'W', 'E', 'B', 'P'});
        assertAcceptedUpload("scan.tiff", "image/tiff",
                new byte[]{'I', 'I', 0x2A, 0x00, 0x08, 0x00, 0x00, 0x00});

        // Accepted text-based legal formats: TXT, MD, CSV, XML, HTML, RTF
        assertAcceptedUpload("notes.txt", "text/plain", "Legal memo text".getBytes(StandardCharsets.UTF_8));
        assertAcceptedUpload("brief.md", "text/markdown", "# Case Brief\nFacts".getBytes(StandardCharsets.UTF_8));
        assertAcceptedUpload("ledger.csv", "text/csv", "date,amount\n2026-01-01,100".getBytes(StandardCharsets.UTF_8));
        assertAcceptedUpload("filing.xml", "application/xml", "<filing><id>1</id></filing>".getBytes(StandardCharsets.UTF_8));
        assertAcceptedUpload("order.html", "text/html", "<html><body>Order</body></html>".getBytes(StandardCharsets.UTF_8));
        assertAcceptedUpload("affidavit.rtf", "application/rtf", "{\\rtf1\\ansi Affidavit}".getBytes(StandardCharsets.US_ASCII));

        // Accepted XLSX (OOXML with xl/workbook.xml)
        assertAcceptedUpload("schedule.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                createZipWithEntry("xl/workbook.xml", "<workbook/>"));

        // Rejected extensions: audio, video, executables, arbitrary archives
        for (String bad : List.of(
                "audio.mp3:audio/mpeg",
                "clip.mp4:video/mp4",
                "sound.wav:audio/wav",
                "track.flac:audio/flac",
                "movie.avi:video/x-msvideo",
                "video.mkv:video/x-matroska",
                "app.exe:application/octet-stream",
                "prog.elf:application/octet-stream",
                "app.apk:application/vnd.android.package-archive",
                "bundle.zip:application/zip",
                "bundle.rar:application/vnd.rar",
                "bundle.7z:application/x-7z-compressed",
                "disk.iso:application/x-iso9660-image"
        )) {
            String[] parts = bad.split(":");
            assertThrows(ResponseStatusException.class, () -> service.initiate(
                    new InitiateUploadCommand(USER_1, parts[0], parts[1], 128L)
            ), "Expected rejection for " + parts[0]);
        }

        // Disguised binaries: MP4 bytes as image.jpg, ELF bytes as document.txt, plain ZIP as fake.xlsx, malformed DOCX
        assertDisguisedRejected("image.jpg", "image/jpeg",
                new byte[]{0x00, 0x00, 0x00, 0x18, 'f', 't', 'y', 'p', 'm', 'p', '4', '2'},
                ValidationErrorCode.INVALID_FILE_SIGNATURE);
        assertDisguisedRejected("document.txt", "text/plain",
                new byte[]{0x7F, 'E', 'L', 'F', 0x02, 0x01, 0x01, 0x00},
                ValidationErrorCode.INVALID_FILE_SIGNATURE);
        assertDisguisedRejected("fake.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                createZipWithEntry("random.txt", "not an xlsx"),
                ValidationErrorCode.MALFORMED_FILE);
        assertDisguisedRejected("broken.docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                createZipWithEntry("other.xml", "<other/>"),
                ValidationErrorCode.MALFORMED_FILE);

        // FileCategory classification sanity check
        assertEquals(DocumentUploadPolicy.FileCategory.PDF, DocumentUploadPolicy.classifyExtension("a.pdf"));
        assertEquals(DocumentUploadPolicy.FileCategory.OFFICE_DOCUMENT, DocumentUploadPolicy.classifyExtension("a.docx"));
        assertEquals(DocumentUploadPolicy.FileCategory.IMAGE, DocumentUploadPolicy.classifyExtension("a.tiff"));
        assertEquals(DocumentUploadPolicy.FileCategory.TEXT, DocumentUploadPolicy.classifyExtension("a.csv"));
        assertEquals(DocumentUploadPolicy.FileCategory.MEDIA, DocumentUploadPolicy.classifyExtension("a.mp4"));
        assertEquals(DocumentUploadPolicy.FileCategory.REJECTED_BINARY, DocumentUploadPolicy.classifyExtension("a.zip"));
    }

    private void assertAcceptedUpload(String fileName, String mimeType, byte[] bytes) {
        String permanentKey = DocumentStorageKeys.userDocumentOriginalKey(USER_1, UUID.randomUUID());
        UploadInitiationResult init = service.initiate(new InitiateUploadCommand(
                USER_1, fileName, mimeType, (long) bytes.length
        ));
        when(storagePort.headObject(init.stagingKey()))
                .thenReturn(new WorkspaceStoragePort.StoredObjectHead(bytes.length, mimeType, "\"etag-ok\""));
        when(storagePort.downloadBytes(init.stagingKey())).thenReturn(bytes);

        UploadResult result = service.confirmUpload(new ConfirmUploadCommand(
                USER_1, init.uploadSessionId(), permanentKey
        ));
        assertEquals(permanentKey, result.permanentObjectKey());
    }

    private void assertDisguisedRejected(String fileName, String mimeType, byte[] bytes, ValidationErrorCode expectedCode) {
        String permanentKey = DocumentStorageKeys.userDocumentOriginalKey(USER_1, UUID.randomUUID());
        UploadInitiationResult init = service.initiate(new InitiateUploadCommand(
                USER_1, fileName, mimeType, (long) bytes.length
        ));
        when(storagePort.headObject(init.stagingKey()))
                .thenReturn(new WorkspaceStoragePort.StoredObjectHead(bytes.length, mimeType, "\"etag-bad\""));
        when(storagePort.downloadBytes(init.stagingKey())).thenReturn(bytes);

        UploadValidationException ex = assertThrows(UploadValidationException.class, () -> service.confirmUpload(
                new ConfirmUploadCommand(USER_1, init.uploadSessionId(), permanentKey)
        ));
        assertEquals(expectedCode, ex.getErrorCode());
    }

    private static byte[] createZipWithEntry(String entryName, String content) throws Exception {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream();
             ZipOutputStream zos = new ZipOutputStream(out)) {
            zos.putNextEntry(new ZipEntry(entryName));
            zos.write(content.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            zos.finish();
            return out.toByteArray();
        }
    }

    @Test
    @DisplayName("Rejects malicious/arbitrary permanent keys and cross-user session access")
    void rejectsMaliciousPathsAndCrossUserAccess() {
        UploadInitiationResult init = service.initiate(new InitiateUploadCommand(
                USER_1, "safe.pdf", "application/pdf", 100L
        ));

        assertThrows(IllegalArgumentException.class, () -> service.confirmUpload(
                new ConfirmUploadCommand(USER_1, init.uploadSessionId(), "../evil/path")
        ));
        assertThrows(IllegalArgumentException.class, () -> service.confirmUpload(
                new ConfirmUploadCommand(USER_1, init.uploadSessionId(), init.stagingKey())
        ));
        assertThrows(UploadSessionNotFoundException.class, () -> service.confirmUpload(
                new ConfirmUploadCommand(USER_2, init.uploadSessionId(),
                        DocumentStorageKeys.userDocumentOriginalKey(USER_2, UUID.randomUUID()))
        ));

        service.cancelUpload(USER_1, init.uploadSessionId());
        assertEquals(UploadSessionStatus.CANCELLED, sessions.get(init.uploadSessionId()).getStatus());
        verify(storagePort).deleteObject(init.stagingKey());
        assertThrows(UploadStateException.class, () -> service.generateUploadUrl(USER_1, init.uploadSessionId()));
    }

    @Test
    @DisplayName("Rejects confirmUpload for CANCELLED, EXPIRED, REJECTED, and FAILED sessions without calling CopyObject")
    void rejectsConfirmOnTerminalAndExpiredStates() {
        String permanentKey = DocumentStorageKeys.userDocumentOriginalKey(USER_1, UUID.randomUUID());

        // CANCELLED
        UploadInitiationResult cancelled = service.initiate(new InitiateUploadCommand(
                USER_1, "c.pdf", "application/pdf", 128L
        ));
        service.cancelUpload(USER_1, cancelled.uploadSessionId());
        assertThrows(UploadStateException.class, () -> service.confirmUpload(
                new ConfirmUploadCommand(USER_1, cancelled.uploadSessionId(), permanentKey)
        ));

        // EXPIRED (past expiresAt)
        UploadInitiationResult expired = service.initiate(new InitiateUploadCommand(
                USER_1, "e.pdf", "application/pdf", 128L
        ));
        sessions.get(expired.uploadSessionId()).setExpiresAt(java.time.Instant.now().minusSeconds(60));
        assertThrows(UploadStateException.class, () -> service.confirmUpload(
                new ConfirmUploadCommand(USER_1, expired.uploadSessionId(), permanentKey)
        ));
        assertEquals(UploadSessionStatus.EXPIRED, sessions.get(expired.uploadSessionId()).getStatus());

        // REJECTED & FAILED
        UploadInitiationResult rejected = service.initiate(new InitiateUploadCommand(
                USER_1, "r.pdf", "application/pdf", 128L
        ));
        sessions.get(rejected.uploadSessionId()).setStatus(UploadSessionStatus.REJECTED);
        assertThrows(UploadStateException.class, () -> service.confirmUpload(
                new ConfirmUploadCommand(USER_1, rejected.uploadSessionId(), permanentKey)
        ));

        UploadInitiationResult failed = service.initiate(new InitiateUploadCommand(
                USER_1, "f.pdf", "application/pdf", 128L
        ));
        sessions.get(failed.uploadSessionId()).setStatus(UploadSessionStatus.FAILED);
        assertThrows(UploadStateException.class, () -> service.confirmUpload(
                new ConfirmUploadCommand(USER_1, failed.uploadSessionId(), permanentKey)
        ));

        verify(storagePort, never()).copyObject(anyString(), anyString());
    }

    private static byte[] createValidPdfBytes() throws Exception {
        try (PDDocument doc = new PDDocument();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            doc.addPage(new PDPage());
            doc.save(out);
            return out.toByteArray();
        }
    }

    private static byte[] createEncryptedPdfBytes(String password) throws Exception {
        try (PDDocument doc = new PDDocument();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            doc.addPage(new PDPage());
            StandardProtectionPolicy policy = new StandardProtectionPolicy(password, password, new AccessPermission());
            policy.setEncryptionKeyLength(128);
            doc.protect(policy);
            doc.save(out);
            return out.toByteArray();
        }
    }

    private static byte[] createValidDocxBytes() throws Exception {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream();
             ZipOutputStream zos = new ZipOutputStream(out)) {
            zos.putNextEntry(new ZipEntry("[Content_Types].xml"));
            zos.write("<Types/>".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry("word/document.xml"));
            zos.write("<w:document/>".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            zos.finish();
            return out.toByteArray();
        }
    }
}
