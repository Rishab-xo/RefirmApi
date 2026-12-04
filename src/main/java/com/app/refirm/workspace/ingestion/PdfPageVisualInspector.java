package com.app.refirm.workspace.ingestion;

import org.apache.pdfbox.contentstream.operator.Operator;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdfparser.PDFStreamParser;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.graphics.PDXObject;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotation;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationWidget;
import org.apache.pdfbox.pdmodel.interactive.form.PDAcroForm;
import org.apache.pdfbox.pdmodel.interactive.form.PDField;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Inspects PDFBox page resources ({@link PDResources}, {@link PDImageXObject},
 * {@link PDFormXObject}, {@link PDFont}), content-stream drawing operators, and
 * AcroForm / annotation layers to guide blank-page skipping and hybrid OCR routing.
 */
final class PdfPageVisualInspector {

    private static final int MAX_FORM_XOBJECT_DEPTH = 2;
    private static final int MIN_IMAGE_DIM_IGNORE = 60;
    private static final int MIN_SIGNIFICANT_IMAGE_DIM = 120;

    private static final Set<String> VISIBLE_PAINTING_OPERATORS = Set.of(
            "Tj", "TJ", "'", "\"", "Do",
            "f", "F", "f*", "S", "s", "B", "B*", "b", "b*", "sh"
    );

    private PdfPageVisualInspector() {}

    static OcrQualityGate.PageVisualHints inspectPageVisuals(PDPage page) {
        if (page == null) {
            return OcrQualityGate.PageVisualHints.none();
        }

        PDRectangle mediaBox = page.getMediaBox();
        double pageArea = (mediaBox != null && mediaBox.getWidth() > 0 && mediaBox.getHeight() > 0)
                ? (double) mediaBox.getWidth() * mediaBox.getHeight()
                : 595.0 * 842.0;

        VisualInspectionAccumulator acc = new VisualInspectionAccumulator();
        inspectResourcesRecursive(page.getResources(), pageArea, 0, acc, new HashSet<>());

        return new OcrQualityGate.PageVisualHints(
                acc.hasSignificantImage,
                Math.min(1.0, acc.maxImageAreaRatio),
                acc.hasInvisibleOcrFont
        );
    }

    /**
     * Returns {@code true} when a PDF page has zero XObjects/images, zero annotations,
     * and zero visible text/path/shading painting operators in its content streams.
     */
    static boolean hasNoVisibleContent(PDPage page) {
        if (page == null) {
            return true;
        }
        try {
            List<PDAnnotation> annotations = page.getAnnotations();
            if (annotations != null && !annotations.isEmpty()) {
                return false;
            }
        } catch (Exception ignored) {
            // Fall through to resource and stream checks
        }

        PDResources resources = page.getResources();
        if (resources != null && resources.getXObjectNames().iterator().hasNext()) {
            return false;
        }
        if (!page.hasContents()) {
            return true;
        }

        try {
            PDFStreamParser parser = new PDFStreamParser(page);
            parser.parse();
            for (Object token : parser.getTokens()) {
                if (token instanceof Operator op && VISIBLE_PAINTING_OPERATORS.contains(op.getName())) {
                    return false;
                }
            }
            return true;
        } catch (Exception e) {
            // If stream cannot be parsed cleanly, defer to raster rendering / corruption checks
            return false;
        }
    }

    /**
     * Recovers populated AcroForm field values and text annotations attached to a PDF page
     * so digital e-filed court forms are not unnecessarily routed to Vision OCR.
     */
    static String extractAnnotationsAndAcroFormText(PDDocument doc, PDPage page) {
        if (page == null) {
            return "";
        }
        Set<String> recoveredLines = new LinkedHashSet<>();
        try {
            PDAcroForm acroForm = doc != null && doc.getDocumentCatalog() != null
                    ? doc.getDocumentCatalog().getAcroForm()
                    : null;

            List<PDAnnotation> annotations = page.getAnnotations();
            if (annotations != null) {
                for (PDAnnotation annotation : annotations) {
                    if (annotation == null) continue;
                    String contents = annotation.getContents();
                    if (contents != null && !contents.isBlank()) {
                        recoveredLines.add(contents.trim());
                    }
                    if (annotation instanceof PDAnnotationWidget && acroForm != null) {
                        for (PDField field : acroForm.getFieldTree()) {
                            if (field == null) continue;
                            boolean belongsToPage = field.getWidgets().stream()
                                    .anyMatch(w -> w.getCOSObject() == annotation.getCOSObject());
                            if (belongsToPage) {
                                String label = field.getAlternateFieldName() != null && !field.getAlternateFieldName().isBlank()
                                        ? field.getAlternateFieldName().trim()
                                        : field.getFullyQualifiedName();
                                String val = field.getValueAsString();
                                if (val != null && !val.isBlank()) {
                                    recoveredLines.add((label != null && !label.isBlank() ? label + ": " : "") + val.trim());
                                }
                            }
                        }
                    }
                }
            }
        } catch (Exception ignored) {
            // Best-effort digital recovery; ignore malformed annotation trees
        }
        return String.join("\n", recoveredLines);
    }

    private static void inspectResourcesRecursive(
            PDResources resources,
            double pageArea,
            int depth,
            VisualInspectionAccumulator acc,
            Set<COSBase> visited
    ) {
        if (resources == null || depth > MAX_FORM_XOBJECT_DEPTH) {
            return;
        }
        if (resources.getCOSObject() != null && !visited.add(resources.getCOSObject())) {
            return;
        }

        for (COSName fontName : resources.getFontNames()) {
            try {
                PDFont font = resources.getFont(fontName);
                if (font != null && font.getName() != null) {
                    String lowerFont = font.getName().toLowerCase(Locale.ROOT);
                    if (lowerFont.contains("glyphless")
                            || lowerFont.contains("invisible")
                            || lowerFont.contains("hidden")) {
                        acc.hasInvisibleOcrFont = true;
                    }
                }
            } catch (Exception ignored) {
                // Ignore malformed individual font entries
            }
        }

        for (COSName xobjName : resources.getXObjectNames()) {
            try {
                PDXObject xObject = resources.getXObject(xobjName);
                if (xObject instanceof PDImageXObject imageXObject) {
                    int width = imageXObject.getWidth();
                    int height = imageXObject.getHeight();
                    if (width < MIN_IMAGE_DIM_IGNORE || height < MIN_IMAGE_DIM_IGNORE) {
                        continue;
                    }
                    if (width >= MIN_SIGNIFICANT_IMAGE_DIM && height >= MIN_SIGNIFICANT_IMAGE_DIM) {
                        acc.hasSignificantImage = true;
                    }
                    double areaRatio = ((double) width * height) / pageArea;
                    if (areaRatio > acc.maxImageAreaRatio) {
                        acc.maxImageAreaRatio = areaRatio;
                    }
                } else if (xObject instanceof PDFormXObject formXObject && depth < MAX_FORM_XOBJECT_DEPTH) {
                    inspectResourcesRecursive(formXObject.getResources(), pageArea, depth + 1, acc, visited);
                }
            } catch (Exception ignored) {
                // Ignore malformed individual XObject entries
            }
        }
    }

    private static final class VisualInspectionAccumulator {
        boolean hasSignificantImage = false;
        double maxImageAreaRatio = 0.0;
        boolean hasInvisibleOcrFont = false;
    }
}
