package com.app.refirm.workspace;

import com.app.refirm.workspace.domain.ExtractedPage;
import com.app.refirm.workspace.ingestion.OcrQualityGate;
import com.app.refirm.workspace.ingestion.PageOcrProvider;
import com.app.refirm.workspace.ingestion.PdfBoxDocumentPageExtractor;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class OcrQualityGateTest {

    private final OcrQualityGate qualityGate = new OcrQualityGate();

    @Test
    @DisplayName("Legible multi-page document passes quality gate")
    void legibleMultiPageDocumentPasses() {
        List<ExtractedPage> pages = List.of(
                new ExtractedPage(1, "IN THE HIGH COURT OF DELHI AT NEW DELHI\nCIVIL WRIT PETITION NO. 4501 OF 2023\nIN THE MATTER OF: ABC CORP VS XYZ LTD"),
                new ExtractedPage(2, "The petitioner claims compensation of INR 50,00,000 for breach of commercial contract dated 12th January 2022.")
        );

        OcrQualityGate.QualityCheckResult result = qualityGate.evaluate(pages);

        assertThat(result.passed()).isTrue();
        assertThat(result.failureReason()).isNull();
        assertThat(result.sanitizedPages()).hasSize(2);
        assertThat(result.sanitizedPages().get(0).pageNumber()).isEqualTo(1);
    }

    @Test
    @DisplayName("Empty or null page list is rejected")
    void emptyOrNullPageListIsRejected() {
        OcrQualityGate.QualityCheckResult nullResult = qualityGate.evaluate(null);
        assertThat(nullResult.passed()).isFalse();
        assertThat(nullResult.failureReason()).contains("No pages extracted");

        OcrQualityGate.QualityCheckResult emptyResult = qualityGate.evaluate(Collections.emptyList());
        assertThat(emptyResult.passed()).isFalse();
        assertThat(emptyResult.failureReason()).contains("No pages extracted");
    }

    @Test
    @DisplayName("Document with < 40 alphanumeric characters is rejected")
    void shortTextIsRejected() {
        List<ExtractedPage> pages = List.of(
                new ExtractedPage(1, "Short scan ok")
        );

        OcrQualityGate.QualityCheckResult result = qualityGate.evaluate(pages);

        assertThat(result.passed()).isFalse();
        assertThat(result.failureReason()).contains("insufficient text");
    }

    @Test
    @DisplayName("Corrupt scan with excessive non-alphanumeric noise (< 0.35 ratio) is rejected")
    void symbolHeavyGibberishIsRejected() {
        String gibberish = "ABC $$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$$ "
                + "&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&&& "
                + "!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!! "
                + "1234567890 1234567890 1234567890 1234567890";

        List<ExtractedPage> pages = List.of(new ExtractedPage(1, gibberish));

        OcrQualityGate.QualityCheckResult result = qualityGate.evaluate(pages);

        assertThat(result.passed()).isFalse();
        assertThat(result.failureReason()).contains("quality is too low");
    }

    @Test
    @DisplayName("Typed title + embedded PDImageXObject routes to EMBEDDED_IMAGE_OR_STAMP -> VISION_LLM")
    void hybridPageWithEmbeddedImageRoutesToVisionLlm() throws IOException {
        byte[] pdfBytes = createPdfBytes(
                List.of(
                        "ANNEXURE P-1: CHEQUE RETURN MEMO",
                        "Issued by State Bank of India, Connaught Place Branch"
                ),
                true
        );

        AtomicInteger visionCalls = new AtomicInteger(0);
        PageOcrProvider mockVision = (pageNumber, imageBytes, mimeType) -> {
            visionCalls.incrementAndGet();
            assertThat(imageBytes).isNotEmpty();
            assertThat(mimeType).isEqualTo("image/png");
            return "ANNEXURE P-1: CHEQUE RETURN MEMO\nCheque No. 884921\nReason: Funds Insufficient";
        };

        PdfBoxDocumentPageExtractor extractor = new PdfBoxDocumentPageExtractor(qualityGate, mockVision);
        List<ExtractedPage> pages = extractor.extractPages("cheque_memo.pdf", pdfBytes);

        assertThat(visionCalls.get()).isEqualTo(1);
        assertThat(pages).hasSize(1);
        assertThat(pages.get(0).extractionSource()).isEqualTo(ExtractedPage.SOURCE_VISION_LLM);
        assertThat(pages.get(0).illegible()).isFalse();
        assertThat(pages.get(0).rawText()).contains("884921");
    }

    @Test
    @DisplayName("Dense bank statement table routes to DENSE_TABLE_LAYOUT -> VISION_LLM and safely falls back to PDFBOX if provider is null")
    void denseFinancialTableRoutesToVisionAndFallsBackSafely() throws IOException {
        List<String> bankStatementLines = List.of(
                "STATE BANK OF INDIA STATEMENT OF ACCOUNT",
                "01/01/2024 NEFT INWARD TRANSFER 45,000.00 CR",
                "03/01/2024 ATM WITHDRAWAL 5,000.00 DR",
                "05/01/2024 CHEQUE 884921 CLEARED 12,500.50 DR",
                "09/01/2024 UPI PAYMENT MERCHANTS 1,250.00 DR",
                "12/01/2024 IMPS REFUND RECEIVED 3,000.00 CR",
                "15/01/2024 RTGS VENDOR SETTLEMENT 22,000.00 DR",
                "18/01/2024 INTEREST CREDIT Rs. 450.25 CR",
                "22/01/2024 SERVICE CHARGES 118.00 DR"
        );

        String joined = String.join("\n", bankStatementLines);
        OcrQualityGate.PageQualityResult verdict = qualityGate.evaluateSinglePage(1, joined);
        assertThat(verdict.verdict()).isEqualTo(OcrQualityGate.PageVerdict.DENSE_TABLE_LAYOUT);

        byte[] pdfBytes = createPdfBytes(bankStatementLines, false);

        // 1. With Vision OCR provider -> routes to VISION_LLM
        AtomicInteger visionCalls = new AtomicInteger(0);
        PdfBoxDocumentPageExtractor visionExtractor = new PdfBoxDocumentPageExtractor(
                qualityGate,
                (pageNum, img, mime) -> {
                    visionCalls.incrementAndGet();
                    return "| Date | Particulars | Amount |\n|---|---|---|\n| 05/01/2024 | Cheque 884921 | 12,500.50 DR |";
                }
        );
        List<ExtractedPage> visionPages = visionExtractor.extractPages("bank_statement.pdf", pdfBytes);
        assertThat(visionCalls.get()).isEqualTo(1);
        assertThat(visionPages).hasSize(1);
        assertThat(visionPages.get(0).extractionSource()).isEqualTo(ExtractedPage.SOURCE_VISION_LLM);
        assertThat(visionPages.get(0).rawText()).contains("| 05/01/2024 | Cheque 884921 |");

        // 2. Without Vision OCR provider (null) -> falls back safely to PDFBOX text instead of losing statement
        PdfBoxDocumentPageExtractor fallbackExtractor = new PdfBoxDocumentPageExtractor(qualityGate, null);
        List<ExtractedPage> fallbackPages = fallbackExtractor.extractPages("bank_statement.pdf", pdfBytes);
        assertThat(fallbackPages).hasSize(1);
        assertThat(fallbackPages.get(0).extractionSource()).isEqualTo(ExtractedPage.SOURCE_PDFBOX);
        assertThat(fallbackPages.get(0).illegible()).isFalse();
        assertThat(fallbackPages.get(0).rawText()).contains("884921");
    }

    @Test
    @DisplayName("Clean bilingual English + Unicode Hindi text stays CLEAN and digital PDF uses zero Vision calls")
    void cleanBilingualAndDigitalPdfStaysClean() throws IOException {
        String bilingualHindiText = "IN THE CONSUMER COMMISSION: धारा 35 उपभोक्ता संरक्षण अधिनियम 2019 के अंतर्गत "
                + "वादी राम कुमार बनाम प्रतिवादी बैंक के विरुद्ध सेवा में कमी एवं मुआवजा ₹50,000 हेतु परिवाद प्रस्तुत किया गया।";

        OcrQualityGate.PageQualityResult bilingualResult = qualityGate.evaluateSinglePage(
                1, bilingualHindiText, OcrQualityGate.PageVisualHints.none()
        );
        assertThat(bilingualResult.verdict()).isEqualTo(OcrQualityGate.PageVerdict.CLEAN);

        byte[] cleanDigitalPdf = createPdfBytes(
                List.of(
                        "BEFORE THE DISTRICT CONSUMER DISPUTES REDRESSAL COMMISSION",
                        "Complaint under Section 35 of the Consumer Protection Act, 2019.",
                        "The Complainant paid Rs. 50,000 on 10th March 2024 via bank transfer",
                        "and seeks full refund along with statutory interest and costs."
                ),
                false
        );

        AtomicInteger visionCalls = new AtomicInteger(0);
        PdfBoxDocumentPageExtractor extractor = new PdfBoxDocumentPageExtractor(
                qualityGate,
                (pageNum, img, mime) -> {
                    visionCalls.incrementAndGet();
                    return "Should not be called";
                }
        );

        List<ExtractedPage> pages = extractor.extractPages("complaint.pdf", cleanDigitalPdf);
        assertThat(visionCalls.get()).isZero();
        assertThat(pages).hasSize(1);
        assertThat(pages.get(0).extractionSource()).isEqualTo(ExtractedPage.SOURCE_PDFBOX);
        assertThat(pages.get(0).illegible()).isFalse();
    }

    @Test
    @DisplayName("KrutiDev ASCII gibberish routes to LEGACY_FONT_GIBBERISH -> VISION_LLM")
    void krutiDevLegacyGibberishRoutesToVisionLlm() throws IOException {
        String krutiDevLine = "izfroknh us dgk fd oknh dh ;kfpdk fujLr dh tk;s vkSj ekeys dk fuLrkj.k fd;k tk;s";

        OcrQualityGate.PageQualityResult gateResult = qualityGate.evaluateSinglePage(1, krutiDevLine);
        assertThat(gateResult.verdict()).isEqualTo(OcrQualityGate.PageVerdict.LEGACY_FONT_GIBBERISH);

        byte[] krutiDevPdf = createPdfBytes(List.of(krutiDevLine), false);
        AtomicInteger visionCalls = new AtomicInteger(0);
        PdfBoxDocumentPageExtractor extractor = new PdfBoxDocumentPageExtractor(
                qualityGate,
                (pageNum, img, mime) -> {
                    visionCalls.incrementAndGet();
                    return "प्रतिवादी ने कहा कि वादी की याचिका निरस्त की जाये और मामले का निस्तारण किया जाये";
                }
        );

        List<ExtractedPage> pages = extractor.extractPages("legacy_hindi.pdf", krutiDevPdf);
        assertThat(visionCalls.get()).isEqualTo(1);
        assertThat(pages).hasSize(1);
        assertThat(pages.get(0).extractionSource()).isEqualTo(ExtractedPage.SOURCE_VISION_LLM);
        assertThat(pages.get(0).rawText()).contains("प्रतिवादी");
    }

    @Test
    @DisplayName("Invisible OCR fonts and corrupt digit-substitution noise trigger NEEDS_OCR")
    void invisibleOcrFontAndCorruptNoiseTriggerNeedsOcr() {
        OcrQualityGate.PageQualityResult invisibleFontVerdict = qualityGate.evaluateSinglePage(
                1,
                "This page has clean looking text extracted from an invisible GlyphLessFont layer.",
                new OcrQualityGate.PageVisualHints(false, 0.0, true)
        );
        assertThat(invisibleFontVerdict.verdict()).isEqualTo(OcrQualityGate.PageVerdict.NEEDS_OCR);

        OcrQualityGate.PageQualityResult corruptNoiseVerdict = qualityGate.evaluateSinglePage(
                1,
                "th3 c0urt 0rd3r was p4ss3d against th3 r3sp0ndent on 12th March 2024."
        );
        assertThat(corruptNoiseVerdict.verdict()).isEqualTo(OcrQualityGate.PageVerdict.NEEDS_OCR);
    }

    @Test
    @DisplayName("Digital legal prose with dot-separated dates (02.02.2024) and chainage decimals (KM 1.100) stays CLEAN")
    void digitalLegalProseWithDotDatesStaysClean() {
        String legalBriefPage = """
                HIGH COURT OF KARNATAKA — COMMERCIAL APPEAL NO. 1094 / 2025
                Paragraph 1. With reference to Running Account Bill No. RA-001/1 under EPC Contract
                Agreement No. NHAI/KA/2023/8841, certified work amounting to Rs. 126,750.00
                was executed at Chainage KM 1.100 in compliance with Clause 14.3 of the Contract.
                The Arbitral Tribunal erred in overlooking Exhibit C-001 and entries dated
                02.02.2024, contrary to Section 34(2A) of the Arbitration Act, 1996.
                Paragraph 2. With reference to Running Account Bill No. RA-001/2 under EPC Contract
                Agreement No. NHAI/KA/2023/8841, certified work amounting to Rs. 128,500.00
                was executed at Chainage KM 1.200 in compliance with Clause 14.3 of the Contract.
                The Arbitral Tribunal erred in overlooking Exhibit C-001 and entries dated
                02.03.2024, contrary to Section 34(2A) of the Arbitration Act, 1996.
                """;
        OcrQualityGate.PageQualityResult verdict = qualityGate.evaluateSinglePage(1, legalBriefPage);
        assertThat(verdict.verdict()).isEqualTo(OcrQualityGate.PageVerdict.CLEAN);
    }

    private byte[] createPdfBytes(List<String> lines, boolean embedSignificantImage) throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);

            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(PDType1Font.HELVETICA, 11);
                cs.newLineAtOffset(50, 760);
                for (String line : lines) {
                    cs.showText(line);
                    cs.newLineAtOffset(0, -16);
                }
                cs.endText();

                if (embedSignificantImage) {
                    BufferedImage bufferedImage = new BufferedImage(300, 200, BufferedImage.TYPE_INT_RGB);
                    Graphics2D g = bufferedImage.createGraphics();
                    g.setColor(Color.WHITE);
                    g.fillRect(0, 0, 300, 200);
                    g.setColor(Color.BLUE);
                    g.drawRect(10, 10, 280, 180);
                    g.dispose();

                    PDImageXObject pdImage = LosslessFactory.createFromImage(doc, bufferedImage);
                    cs.drawImage(pdImage, 50, 400, 300, 200);
                }
            }

            try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                doc.save(out);
                return out.toByteArray();
            }
        }
    }
}
