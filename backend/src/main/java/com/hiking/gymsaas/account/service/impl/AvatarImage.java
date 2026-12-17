package com.hiking.gymsaas.account.service.impl;

import com.hiking.gymsaas.common.exception.BusinessException;
import com.hiking.gymsaas.common.exception.ErrorCode;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Base64;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;

final class AvatarImage {
    private static final int MAX_BYTES = 256 * 1024;
    private static final String JPEG = "data:image/jpeg;base64,";
    private static final String PNG = "data:image/png;base64,";

    private AvatarImage() { }

    static String normalize(String data) {
        boolean png = data.startsWith(PNG);
        String prefix = png ? PNG : JPEG;
        if (!data.startsWith(prefix) || data.length() > prefix.length() + 4 * ((MAX_BYTES + 2) / 3)) {
            throw invalid();
        }
        try {
            byte[] bytes = Base64.getDecoder().decode(data.substring(prefix.length()));
            if (bytes.length > MAX_BYTES) throw invalid();
            try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
                var readers = ImageIO.getImageReaders(input);
                if (!readers.hasNext()) throw invalid();
                var reader = readers.next();
                try {
                    String format = png ? "png" : "jpeg";
                    if (!format.equalsIgnoreCase(reader.getFormatName())) throw invalid();
                    reader.setInput(input, true, true);
                    int width = reader.getWidth(0), height = reader.getHeight(0);
                    if (width < 1 || height < 1 || width > 1024 || height > 1024) throw invalid();
                    reader.addIIOReadWarningListener((source, message) -> { throw invalid(); });
                    var source = reader.read(0);
                    // Draw pixels only, dropping embedded metadata and any trailing payload.
                    int edge = Math.min(width, height);
                    int size = Math.min(edge, png ? 240 : 384);
                    int x = (width - edge) / 2, y = (height - edge) / 2;
                    var image = new BufferedImage(size, size, png ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB);
                    var graphics = image.createGraphics();
                    try {
                        graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                        graphics.drawImage(source, 0, 0, size, size, x, y, x + edge, y + edge, null);
                    } finally {
                        graphics.dispose();
                    }
                    var output = new ByteArrayOutputStream();
                    try (var stream = new MemoryCacheImageOutputStream(output)) {
                        if (!ImageIO.write(image, format, stream)) throw invalid();
                    }
                    if (output.size() > MAX_BYTES) throw invalid();
                    return prefix + Base64.getEncoder().encodeToString(output.toByteArray());
                } finally {
                    reader.dispose();
                }
            }
        } catch (IOException | RuntimeException ex) {
            throw invalid();
        }
    }

    private static BusinessException invalid() {
        return new BusinessException(ErrorCode.VALIDATION_ERROR);
    }
}
