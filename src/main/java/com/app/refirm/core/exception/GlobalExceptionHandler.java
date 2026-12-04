package com.app.refirm.core.exception;

import com.app.refirm.workspace.ingestion.OcrProviderUnavailableException;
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
}
