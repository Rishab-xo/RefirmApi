package com.app.refirm.workspace.ingestion;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

/**
 * Offline / CI no-op {@link PageOcrProvider} selected when {@code app.ocr.provider=noop}.
 * Allows Spring Boot startup and all PDFBox/digital document tests to pass without GCP or Gemini keys.
 */
@Service
@ConditionalOnProperty(name = "app.ocr.provider", havingValue = "noop")
public class NoopPageOcrService implements PageOcrProvider {

    @Override
    public String transcribePageImage(int pageNumber, byte[] imageBytes, String mimeType) {
        return "[ILLEGIBLE]";
    }

    @Override
    public OcrTranscriptionResult transcribePageWithResult(
            int pageNumber,
            byte[] imageBytes,
            String mimeType,
            OcrResolutionHint resolutionHint
    ) {
        return new OcrTranscriptionResult("[ILLEGIBLE]", 0, "noop", false);
    }

    @Override
    public boolean isAvailable() {
        return false;
    }

    @Override
    public String getProviderModelName() {
        return "noop";
    }
}
