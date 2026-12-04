package com.app.refirm.workspace.ingestion;

import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Pure-Java image preprocessing helper providing EXIF orientation normalization,
 * oversized mobile photo clamping, A0/blueprint DPI clamping, 180-degree rotation
 * for inverted scan recovery, and outer-margin-trimmed grayscale ink-density analysis.
 */
public final class ImagePreprocessor {

    static final double EDGE_MARGIN_FRACTION = 0.04;
    static final int INK_LUMINANCE_THRESHOLD = 200;
    static final int DEFAULT_MAX_LONG_EDGE_PX = 2500;
    static final long DEFAULT_MAX_RENDER_PIXELS = 20_000_000L;
    private static final float MIN_CLAMPED_DPI = 72f;

    public record PreparedImage(BufferedImage image, byte[] encodedBytes, String mimeType, double inkDensity) {}

    private ImagePreprocessor() {}

    /**
     * Computes a safe rendering DPI for a PDF page so large-format sheets (e.g., A0/A1 land surveys)
     * never exceed {@code maxPixels} and trigger an {@link OutOfMemoryError}.
     */
    public static float computeClampedDpi(PDPage page, float targetDpi, long maxPixels) {
        if (page == null) {
            return targetDpi;
        }
        PDRectangle box = page.getCropBox() != null ? page.getCropBox() : page.getMediaBox();
        if (box == null || box.getWidth() <= 0 || box.getHeight() <= 0) {
            return targetDpi;
        }
        double widthInches = box.getWidth() / 72.0;
        double heightInches = box.getHeight() / 72.0;
        double projectedPixels = (widthInches * targetDpi) * (heightInches * targetDpi);
        if (projectedPixels <= maxPixels) {
            return targetDpi;
        }
        double maxDpi = Math.sqrt((double) maxPixels / (widthInches * heightInches));
        return (float) Math.max(MIN_CLAMPED_DPI, Math.floor(maxDpi));
    }

    /**
     * Computes grayscale ink density (luminance &lt; {@value #INK_LUMINANCE_THRESHOLD})
     * across the inner page area excluding a {@value #EDGE_MARGIN_FRACTION} outer margin
     * on all four edges to ignore scanner lid shadows.
     */
    static double computeInkDensity(BufferedImage image) {
        if (image == null || image.getWidth() <= 0 || image.getHeight() <= 0) {
            return 0.0;
        }
        int w = image.getWidth();
        int h = image.getHeight();
        int x0 = (int) Math.round(w * EDGE_MARGIN_FRACTION);
        int x1 = Math.max(x0 + 1, w - x0);
        int y0 = (int) Math.round(h * EDGE_MARGIN_FRACTION);
        int y1 = Math.max(y0 + 1, h - y0);

        long darkPixels = 0;
        long totalPixels = 0;
        for (int y = y0; y < y1; y++) {
            for (int x = x0; x < x1; x++) {
                int rgb = image.getRGB(x, y);
                int r = (rgb >> 16) & 0xFF;
                int g = (rgb >> 8) & 0xFF;
                int b = rgb & 0xFF;
                double luminance = 0.299 * r + 0.587 * g + 0.114 * b;
                if (luminance < INK_LUMINANCE_THRESHOLD) {
                    darkPixels++;
                }
                totalPixels++;
            }
        }
        return totalPixels > 0 ? (double) darkPixels / totalPixels : 0.0;
    }

    /**
     * Decodes a standalone image upload, applies EXIF orientation correction,
     * clamps longest edge to {@value #DEFAULT_MAX_LONG_EDGE_PX} pixels, and measures ink density.
     * For valid WebP payloads when the JVM lacks an {@code ImageIO} WebP reader, validates the
     * RIFF/WEBP container and passes the raw bytes straight through for Vision OCR.
     */
    public static PreparedImage prepareStandaloneImage(byte[] imageBytes, String mimeType) throws IOException {
        BufferedImage decoded = ImageIO.read(new ByteArrayInputStream(imageBytes));
        if (decoded == null) {
            if ("image/webp".equalsIgnoreCase(mimeType)
                    && !ImageIO.getImageReadersByMIMEType("image/webp").hasNext()) {
                if (!isValidWebpContainer(imageBytes)) {
                    throw new IOException("Corrupted or truncated WebP image payload");
                }
                return new PreparedImage(null, imageBytes, mimeType, -1.0);
            }
            throw new IOException("Unable to decode standalone image payload (" + mimeType + ")");
        }

        int orientation = readExifOrientation(imageBytes);
        BufferedImage oriented = decoded;
        boolean transformed = false;
        if (orientation > 1 && orientation <= 8) {
            oriented = applyExifOrientation(decoded, orientation);
            if (oriented != decoded) {
                decoded.flush();
                transformed = true;
            }
        }

        BufferedImage clamped = downscaleIfOversized(oriented, DEFAULT_MAX_LONG_EDGE_PX);
        if (clamped != oriented) {
            oriented.flush();
            transformed = true;
        }

        double inkDensity = computeInkDensity(clamped);
        byte[] outBytes = transformed ? encodePng(clamped) : imageBytes;
        String outMime = transformed ? "image/png" : mimeType;
        return new PreparedImage(clamped, outBytes, outMime, inkDensity);
    }

    static BufferedImage rotate180(BufferedImage src) {
        int w = src.getWidth();
        int h = src.getHeight();
        BufferedImage rotated = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = rotated.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        AffineTransform at = new AffineTransform();
        at.translate(w, h);
        at.rotate(Math.PI);
        g.drawImage(src, at, null);
        g.dispose();
        return rotated;
    }

    static BufferedImage downscaleIfOversized(BufferedImage src, int maxLongEdge) {
        int w = src.getWidth();
        int h = src.getHeight();
        int longEdge = Math.max(w, h);
        if (longEdge <= maxLongEdge || longEdge <= 0) {
            return src;
        }
        double scale = (double) maxLongEdge / longEdge;
        int newW = Math.max(1, (int) Math.round(w * scale));
        int newH = Math.max(1, (int) Math.round(h * scale));
        BufferedImage scaled = new BufferedImage(newW, newH, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = scaled.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.drawImage(src, 0, 0, newW, newH, null);
        g.dispose();
        return scaled;
    }

    static byte[] encodePng(BufferedImage image) throws IOException {
        try (ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
            ImageIO.write(image, "PNG", baos);
            return baos.toByteArray();
        }
    }

    static BufferedImage applyExifOrientation(BufferedImage src, int orientation) {
        int w = src.getWidth();
        int h = src.getHeight();
        int destW = (orientation >= 5 && orientation <= 8) ? h : w;
        int destH = (orientation >= 5 && orientation <= 8) ? w : h;

        AffineTransform at = new AffineTransform();
        switch (orientation) {
            case 2 -> {
                at.scale(-1.0, 1.0);
                at.translate(-w, 0);
            }
            case 3 -> {
                at.translate(w, h);
                at.rotate(Math.PI);
            }
            case 4 -> {
                at.scale(1.0, -1.0);
                at.translate(0, -h);
            }
            case 5 -> {
                at.rotate(-Math.PI / 2.0);
                at.scale(-1.0, 1.0);
            }
            case 6 -> {
                at.translate(h, 0);
                at.rotate(Math.PI / 2.0);
            }
            case 7 -> {
                at.scale(-1.0, 1.0);
                at.translate(-h, 0);
                at.translate(0, w);
                at.rotate(3.0 * Math.PI / 2.0);
            }
            case 8 -> {
                at.translate(0, w);
                at.rotate(3.0 * Math.PI / 2.0);
            }
            default -> {
                return src;
            }
        }

        BufferedImage dest = new BufferedImage(destW, destH, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = dest.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.drawImage(src, at, null);
        g.dispose();
        return dest;
    }

    /**
     * Reads the TIFF Orientation tag (0x0112) from JPEG APP1, PNG eXIf, or WebP EXIF chunks.
     * Returns 1 (normal) when absent or malformed.
     */
    public static int readExifOrientation(byte[] data) {
        if (data == null || data.length < 12) {
            return 1;
        }
        // JPEG APP1 Exif
        if ((data[0] & 0xFF) == 0xFF && (data[1] & 0xFF) == 0xD8) {
            return readJpegExifOrientation(data);
        }
        // PNG eXIf chunk
        if ((data[0] & 0xFF) == 0x89 && data[1] == 'P' && data[2] == 'N' && data[3] == 'G') {
            return readPngExifOrientation(data);
        }
        // WebP RIFF EXIF chunk
        if (data[0] == 'R' && data[1] == 'I' && data[2] == 'F' && data[3] == 'F'
                && data[8] == 'W' && data[9] == 'E' && data[10] == 'B' && data[11] == 'P') {
            return readWebpExifOrientation(data);
        }
        return 1;
    }

    private static int readJpegExifOrientation(byte[] data) {
        int pos = 2;
        while (pos + 4 <= data.length) {
            if ((data[pos] & 0xFF) != 0xFF) {
                break;
            }
            int marker = data[pos + 1] & 0xFF;
            if (marker == 0xDA || marker == 0xD9) {
                break;
            }
            if (marker == 0x00 || (marker >= 0xD0 && marker <= 0xD7)) {
                pos += 2;
                continue;
            }
            int length = ((data[pos + 2] & 0xFF) << 8) | (data[pos + 3] & 0xFF);
            if (length < 2 || pos + 2 + length > data.length) {
                break;
            }
            if (marker == 0xE1 && length >= 8) {
                int payloadOffset = pos + 4;
                if (matchesExifHeader(data, payloadOffset)) {
                    return parseTiffOrientation(data, payloadOffset + 6, pos + 2 + length);
                }
            }
            pos += 2 + length;
        }
        return 1;
    }

    private static int readPngExifOrientation(byte[] data) {
        int pos = 8;
        while (pos + 12 <= data.length) {
            int len = readIntBE(data, pos);
            if (len < 0 || pos + 12L + len > data.length) {
                break;
            }
            String type = new String(data, pos + 4, 4, StandardCharsets.US_ASCII);
            if ("eXIf".equals(type)) {
                int tiffStart = pos + 8;
                if (matchesExifHeader(data, tiffStart)) {
                    tiffStart += 6;
                }
                return parseTiffOrientation(data, tiffStart, pos + 8 + len);
            }
            if ("IEND".equals(type)) {
                break;
            }
            pos += 12 + len;
        }
        return 1;
    }

    private static int readWebpExifOrientation(byte[] data) {
        int pos = 12;
        while (pos + 8 <= data.length) {
            String chunkId = new String(data, pos, 4, StandardCharsets.US_ASCII);
            int size = readIntLE(data, pos + 4);
            if (size < 0 || pos + 8L + size > data.length) {
                break;
            }
            if ("EXIF".equals(chunkId)) {
                int tiffStart = pos + 8;
                if (matchesExifHeader(data, tiffStart)) {
                    tiffStart += 6;
                }
                return parseTiffOrientation(data, tiffStart, pos + 8 + size);
            }
            pos += 8 + size + (size & 1);
        }
        return 1;
    }

    private static boolean matchesExifHeader(byte[] data, int offset) {
        return offset + 6 <= data.length
                && data[offset] == 'E' && data[offset + 1] == 'x'
                && data[offset + 2] == 'i' && data[offset + 3] == 'f'
                && data[offset + 4] == 0 && data[offset + 5] == 0;
    }

    private static int parseTiffOrientation(byte[] data, int tiffStart, int limit) {
        if (tiffStart + 8 > limit) {
            return 1;
        }
        boolean littleEndian;
        if (data[tiffStart] == 'I' && data[tiffStart + 1] == 'I') {
            littleEndian = true;
        } else if (data[tiffStart] == 'M' && data[tiffStart + 1] == 'M') {
            littleEndian = false;
        } else {
            return 1;
        }

        int magic = readShort(data, tiffStart + 2, littleEndian);
        if (magic != 42) {
            return 1;
        }
        int ifdOffset = readInt(data, tiffStart + 4, littleEndian);
        int ifdPos = tiffStart + ifdOffset;
        if (ifdPos < tiffStart || ifdPos + 2 > limit) {
            return 1;
        }
        int entryCount = readShort(data, ifdPos, littleEndian);
        for (int i = 0; i < entryCount; i++) {
            int entryPos = ifdPos + 2 + (i * 12);
            if (entryPos + 12 > limit) {
                break;
            }
            int tag = readShort(data, entryPos, littleEndian);
            if (tag == 0x0112) {
                int val = readShort(data, entryPos + 8, littleEndian);
                return (val >= 1 && val <= 8) ? val : 1;
            }
        }
        return 1;
    }

    private static boolean isValidWebpContainer(byte[] data) {
        if (data == null || data.length < 20) {
            return false;
        }
        if (data[0] != 'R' || data[1] != 'I' || data[2] != 'F' || data[3] != 'F'
                || data[8] != 'W' || data[9] != 'E' || data[10] != 'B' || data[11] != 'P') {
            return false;
        }
        long riffSize = Integer.toUnsignedLong(readIntLE(data, 4));
        if (riffSize < 12 || (8L + riffSize) > data.length) {
            return false;
        }
        String chunkTag = new String(data, 12, 4, StandardCharsets.US_ASCII);
        return "VP8 ".equals(chunkTag) || "VP8L".equals(chunkTag) || "VP8X".equals(chunkTag);
    }

    private static int readShort(byte[] data, int pos, boolean littleEndian) {
        if (littleEndian) {
            return (data[pos] & 0xFF) | ((data[pos + 1] & 0xFF) << 8);
        }
        return ((data[pos] & 0xFF) << 8) | (data[pos + 1] & 0xFF);
    }

    private static int readInt(byte[] data, int pos, boolean littleEndian) {
        return littleEndian ? readIntLE(data, pos) : readIntBE(data, pos);
    }

    private static int readIntBE(byte[] data, int pos) {
        return ((data[pos] & 0xFF) << 24)
                | ((data[pos + 1] & 0xFF) << 16)
                | ((data[pos + 2] & 0xFF) << 8)
                | (data[pos + 3] & 0xFF);
    }

    private static int readIntLE(byte[] data, int pos) {
        return (data[pos] & 0xFF)
                | ((data[pos + 1] & 0xFF) << 8)
                | ((data[pos + 2] & 0xFF) << 16)
                | ((data[pos + 3] & 0xFF) << 24);
    }
}
