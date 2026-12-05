package com.app.refirm.workspace;

import com.app.refirm.workspace.ingestion.BatchPdfOcrProvider;
import com.app.refirm.workspace.ingestion.GoogleDocumentAiOcrProvider;
import com.app.refirm.workspace.ingestion.OcrQuotaLedgerService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.http.MediaType;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class GoogleDocumentAiOcrProviderTest {

    @Test
    @DisplayName("Slices failed scanned pages into <=15-page sub-PDFs, sends imagelessMode without premiumFeatures, and maps text back to original pages")
    void batchSlicesFailedPagesAndReassemblesPageNumbers() throws Exception {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer mockServer = MockRestServiceServer.bindTo(builder).build();
        OcrQuotaLedgerService quotaService = mock(OcrQuotaLedgerService.class);
        when(quotaService.reserveUpTo(eq("google-docai"), eq(15))).thenReturn(15);
        when(quotaService.reserveUpTo(eq("google-docai"), eq(3))).thenReturn(3);

        GoogleDocumentAiOcrProvider provider = new GoogleDocumentAiOcrProvider(
                "proj-123",
                "us",
                "proc-456",
                builder.build(),
                new ObjectMapper(),
                quotaService,
                () -> "mock-oauth-token"
        );

        String endpoint = "https://us-documentai.googleapis.com/v1/projects/proj-123/locations/us/processors/proc-456:process";

        String respBatch1 = buildDocAiJson(15, "Batch1Page");
        String respBatch2 = buildDocAiJson(3, "Batch2Page");

        mockServer.expect(ExpectedCount.once(), requestTo(endpoint))
                .andExpect(req -> {
                    String body = ((MockClientHttpRequest) req).getBodyAsString();
                    assertThat(body).contains("\"imagelessMode\":true");
                    assertThat(body).doesNotContain("premiumFeatures");
                })
                .andRespond(withSuccess(respBatch1, MediaType.APPLICATION_JSON));

        mockServer.expect(ExpectedCount.once(), requestTo(endpoint))
                .andRespond(withSuccess(respBatch2, MediaType.APPLICATION_JSON));

        List<Integer> failedPages = new ArrayList<>();
        for (int p = 3; p <= 20; p++) {
            failedPages.add(p); // 18 non-contiguous failed pages -> 15 + 3 batches
        }

        try (PDDocument pdf = new PDDocument()) {
            for (int i = 0; i < 22; i++) {
                pdf.addPage(new PDPage());
            }

            BatchPdfOcrProvider.BatchPdfOcrResult result = provider.transcribeFailedPdfPages(pdf, failedPages, 150);

            assertThat(result.quotaExceeded()).isFalse();
            assertThat(result.pageTextByOriginalPageNumber()).hasSize(18);
            assertThat(result.pageTextByOriginalPageNumber().get(3)).isEqualTo("Batch1Page_1");
            assertThat(result.pageTextByOriginalPageNumber().get(17)).isEqualTo("Batch1Page_15");
            assertThat(result.pageTextByOriginalPageNumber().get(18)).isEqualTo("Batch2Page_1");
            assertThat(result.pageTextByOriginalPageNumber().get(20)).isEqualTo("Batch2Page_3");
        }

        mockServer.verify();
    }

    @Test
    @DisplayName("Refunds reserved quota when Google Document AI HTTP endpoint returns error on second batch")
    void refundsReservedQuotaOnHttpFailure() throws Exception {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer mockServer = MockRestServiceServer.bindTo(builder).build();
        OcrQuotaLedgerService quotaService = mock(OcrQuotaLedgerService.class);
        when(quotaService.reserveUpTo(eq("google-docai"), eq(15))).thenReturn(15);
        when(quotaService.reserveUpTo(eq("google-docai"), eq(2))).thenReturn(2);

        GoogleDocumentAiOcrProvider provider = new GoogleDocumentAiOcrProvider(
                "proj-123", "us", "proc-456", builder.build(), new ObjectMapper(), quotaService, () -> "tok"
        );

        String endpoint = "https://us-documentai.googleapis.com/v1/projects/proj-123/locations/us/processors/proc-456:process";
        mockServer.expect(requestTo(endpoint)).andRespond(withSuccess(buildDocAiJson(15, "OK"), MediaType.APPLICATION_JSON));
        mockServer.expect(requestTo(endpoint)).andRespond(withServerError());

        List<Integer> failedPages = new ArrayList<>();
        for (int p = 1; p <= 17; p++) failedPages.add(p);

        try (PDDocument pdf = new PDDocument()) {
            for (int i = 0; i < 17; i++) pdf.addPage(new PDPage());
            BatchPdfOcrProvider.BatchPdfOcrResult result = provider.transcribeFailedPdfPages(pdf, failedPages, 150);
            assertThat(result.pageTextByOriginalPageNumber()).hasSize(15);
        }

        verify(quotaService, Mockito.times(1)).refundPages("google-docai", 2);
        verify(quotaService, Mockito.never()).refundPages("google-docai", 15);
    }

    private String buildDocAiJson(int pageCount, String prefix) throws Exception {
        StringBuilder fullText = new StringBuilder();
        List<Map<String, Object>> pages = new ArrayList<>();
        for (int i = 1; i <= pageCount; i++) {
            int start = fullText.length();
            String line = prefix + "_" + i + "\n";
            fullText.append(line);
            int end = fullText.length();
            Map<String, Object> seg = start == 0
                    ? Map.of("endIndex", String.valueOf(end))
                    : Map.of("startIndex", String.valueOf(start), "endIndex", String.valueOf(end));
            pages.add(Map.of("layout", Map.of("textAnchor", Map.of("textSegments", List.of(seg)))));
        }
        return new ObjectMapper().writeValueAsString(Map.of(
                "document", Map.of(
                        "text", fullText.toString(),
                        "pages", pages
                )
        ));
    }
}
