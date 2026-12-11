package com.app.refirm.core.exception;

import com.app.refirm.upload.exception.UploadSessionNotFoundException;
import com.app.refirm.upload.exception.UploadStateException;
import com.app.refirm.upload.exception.UploadValidationException;
import com.app.refirm.workspace.ingestion.OcrProviderUnavailableException;
import com.app.refirm.workspace.service.DocumentStorageException;
import com.app.refirm.workspace.service.StorageObjectNotFoundException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(DuplicateKeyException.class)
    public ResponseEntity<?> duplicateEmailException(DuplicateKeyException ex){
        Map<String, Object> data = new HashMap<>();
        data.put("status",HttpStatus.CONFLICT);
        data.put("message","Email already Exists");
        return ResponseEntity.status(HttpStatus.CONFLICT).body(data);
    }

    @ExceptionHandler(OcrProviderUnavailableException.class)
    public ResponseEntity<Map<String, Object>> handleOcrProviderUnavailable(OcrProviderUnavailableException ex) {
        int retryAfter = ex.getRetryAfterSeconds();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", "OCR_PROVIDER_UNAVAILABLE");
        body.put("retryable", true);
        body.put("retryAfterSeconds", retryAfter);
        body.put("message", "Document scanning service is temporarily experiencing high demand. "
                + "Your file was not saved—please wait a moment and try uploading again.");
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .header(HttpHeaders.RETRY_AFTER, String.valueOf(retryAfter))
                .body(body);
    }

    @ExceptionHandler(StorageObjectNotFoundException.class)
    public ResponseEntity<Map<String, Object>> handleStorageObjectNotFound(StorageObjectNotFoundException ex) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", "STORAGE_OBJECT_NOT_FOUND");
        body.put("message", "Document file was not found in storage.");
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(body);
    }

    @ExceptionHandler(DocumentStorageException.class)
    public ResponseEntity<Map<String, Object>> handleDocumentStorageException(DocumentStorageException ex) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", "DOCUMENT_STORAGE_ERROR");
        body.put("message", "Document storage service is currently unavailable.");
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(body);
    }

    @ExceptionHandler(UploadValidationException.class)
    public ResponseEntity<Map<String, Object>> handleUploadValidation(UploadValidationException ex) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", "UPLOAD_REJECTED");
        body.put("errorCode", ex.getErrorCode().name());
        body.put("message", ex.getMessage());
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY).body(body);
    }

    @ExceptionHandler(UploadSessionNotFoundException.class)
    public ResponseEntity<Map<String, Object>> handleUploadSessionNotFound(UploadSessionNotFoundException ex) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", "UPLOAD_SESSION_NOT_FOUND");
        body.put("message", ex.getMessage());
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(body);
    }

    @ExceptionHandler(UploadStateException.class)
    public ResponseEntity<Map<String, Object>> handleUploadState(UploadStateException ex) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", "UPLOAD_INVALID_STATE");
        body.put("message", ex.getMessage());
        return ResponseEntity.status(HttpStatus.CONFLICT).body(body);
    }
}
