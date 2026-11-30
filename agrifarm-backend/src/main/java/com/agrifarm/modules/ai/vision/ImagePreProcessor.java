package com.agrifarm.modules.ai.vision;

import lombok.Builder;
import lombok.Data;
import org.springframework.stereotype.Component;
import org.springframework.util.MimeType;
import org.springframework.util.MimeTypeUtils;
import org.springframework.web.multipart.MultipartFile;

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Set;

/**
 * Validates and normalizes disease lesion/fin/livestock photos (<= 5 MB, max 1024px)
 * for Gemini Multimodal vision analysis.
 */
@Component
public class ImagePreProcessor {

    public static final long MAX_FILE_SIZE_BYTES = 5L * 1024 * 1024;
    private static final int MAX_DIMENSION_PX = 1024;
    private static final Set<String> ALLOWED_CONTENT_TYPES = Set.of(
            "image/jpeg", "image/jpg", "image/png", "image/webp"
    );

    public ProcessedImage preprocess(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("Image file must not be empty");
        }
        if (file.getSize() > MAX_FILE_SIZE_BYTES) {
            throw new IllegalArgumentException("Image file exceeds maximum allowed size of 5 MB");
        }
        String rawContentType = file.getContentType() != null ? file.getContentType().toLowerCase() : "";
        int semiIdx = rawContentType.indexOf(';');
        String contentType = (semiIdx >= 0 ? rawContentType.substring(0, semiIdx) : rawContentType).trim();
        if (contentType.isEmpty() || "application/octet-stream".equals(contentType)) {
            contentType = inferImageContentType(file.getOriginalFilename());
        }
        if (!ALLOWED_CONTENT_TYPES.contains(contentType)) {
            throw new IllegalArgumentException("Unsupported image format. Allowed: JPEG, PNG, WEBP");
        }

        try {
            byte[] rawBytes = file.getBytes();
            BufferedImage original = ImageIO.read(new ByteArrayInputStream(rawBytes));
            if (original == null) {
                return ProcessedImage.builder()
                        .bytes(rawBytes)
                        .mimeType(MimeTypeUtils.parseMimeType(contentType))
                        .width(0)
                        .height(0)
                        .build();
            }

            BufferedImage resized = resizeIfNeeded(original);
            String format = contentType.contains("png") ? "png" : "jpg";
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(resized, format, out);

            return ProcessedImage.builder()
                    .bytes(out.toByteArray())
                    .mimeType("png".equals(format) ? MimeTypeUtils.IMAGE_PNG : MimeTypeUtils.IMAGE_JPEG)
                    .width(resized.getWidth())
                    .height(resized.getHeight())
                    .build();
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to preprocess image: " + ex.getMessage(), ex);
        }
    }

    private String inferImageContentType(String originalFilename) {
        if (originalFilename == null) {
            return "";
        }
        String lower = originalFilename.toLowerCase();
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) {
            return "image/jpeg";
        }
        if (lower.endsWith(".png")) {
            return "image/png";
        }
        if (lower.endsWith(".webp")) {
            return "image/webp";
        }
        return "";
    }

    private BufferedImage resizeIfNeeded(BufferedImage src) {
        int w = src.getWidth();
        int h = src.getHeight();
        if (w <= MAX_DIMENSION_PX && h <= MAX_DIMENSION_PX) {
            return src;
        }
        double scale = Math.min((double) MAX_DIMENSION_PX / w, (double) MAX_DIMENSION_PX / h);
        int targetW = Math.max(1, (int) Math.round(w * scale));
        int targetH = Math.max(1, (int) Math.round(h * scale));

        BufferedImage dest = new BufferedImage(targetW, targetH, BufferedImage.TYPE_INT_RGB);
        Graphics2D g2d = dest.createGraphics();
        g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g2d.drawImage(src, 0, 0, targetW, targetH, null);
        g2d.dispose();
        return dest;
    }

    @Data
    @Builder
    public static class ProcessedImage {
        private byte[] bytes;
        private MimeType mimeType;
        private int width;
        private int height;
    }
}
