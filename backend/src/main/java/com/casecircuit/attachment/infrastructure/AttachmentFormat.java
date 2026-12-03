package com.casecircuit.attachment.infrastructure;

import java.awt.image.BufferedImage;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.Locale;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;

import com.casecircuit.common.web.ApiFailure;
import org.springframework.http.HttpStatus;

public final class AttachmentFormat {
    public static final long MAX_BYTES = 10 * 1024 * 1024;
    private static final long MAX_PIXELS = 10_000_000;
    private static final int MAX_SIDE = 8192;

    public record Request(String displayName, String contentType, String family) {}

    private AttachmentFormat() {}

    public static Request request(String browserName, String declaredType, long bytes) {
        if (bytes > MAX_BYTES) throw tooLarge();
        if (bytes <= 0) throw ApiFailure.invalid("Select a non-empty attachment.");
        String name = browserName == null ? "" : Normalizer.normalize(browserName, Normalizer.Form.NFC).strip();
        if (name.isEmpty() || name.length() > 160 || name.startsWith(".")
                || name.codePoints().anyMatch(value -> Character.isISOControl(value)
                        || Character.getType(value) == Character.FORMAT || "\\/:*?\"<>|".indexOf(value) >= 0)) {
            throw ApiFailure.invalid("Select a file with a safe display name.");
        }
        String stem = name.split("\\.", 2)[0].strip().toUpperCase(Locale.ROOT);
        if (stem.matches("CON|PRN|AUX|NUL|COM[1-9¹²³]|LPT[1-9¹²³]")) {
            throw ApiFailure.invalid("Select a file with a safe display name.");
        }
        int dot = name.lastIndexOf('.');
        String extension = dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
        String expectedType = switch (extension) {
            case "png" -> "image/png";
            case "jpg", "jpeg" -> "image/jpeg";
            case "txt" -> "text/plain";
            default -> throw unsupported();
        };
        String declared = declaredType == null ? "" : declaredType.split(";", 2)[0].strip().toLowerCase(Locale.ROOT);
        if (!declared.isEmpty() && !declared.equals("application/octet-stream") && !declared.equals(expectedType)) {
            throw unsupported();
        }
        return new Request(name, expectedType, expectedType.substring(expectedType.indexOf('/') + 1));
    }

    static void text(InputStream stream) throws IOException {
        var decoder = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        var prefix = new StringBuilder();
        try (var reader = new InputStreamReader(stream, decoder)) {
            char[] block = new char[4096];
            int count;
            while ((count = reader.read(block)) != -1) {
                for (int i = 0; i < count; i++) {
                    char ch = block[i];
                    if (Character.isISOControl(ch) && ch != '\n' && ch != '\r' && ch != '\t') throw unsupported();
                    if (prefix.length() < 24 && (!prefix.isEmpty() || !Character.isWhitespace(ch) && ch != '\ufeff')) {
                        prefix.append(ch);
                    }
                }
            }
        } catch (CharacterCodingException malformed) {
            throw unsupported();
        }
        String leading = prefix.toString().toLowerCase(Locale.ROOT);
        if (leading.startsWith("#!") || leading.startsWith("<html") || leading.startsWith("<svg")
                || leading.startsWith("<script") || leading.startsWith("<!doctype") || leading.startsWith("<?xml")) {
            throw unsupported();
        }
    }

    static void image(InputStream input, String format, OutputStream output) throws IOException {
        BufferedImage image;
        try (var stream = new MemoryCacheImageInputStream(input)) {
            var readers = ImageIO.getImageReaders(stream);
            if (!readers.hasNext()) throw unsupported();
            var reader = readers.next();
            try {
                if (!reader.getFormatName().equalsIgnoreCase(format)) throw unsupported();
                reader.setInput(stream, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width < 1 || height < 1 || width > MAX_SIDE || height > MAX_SIDE || (long) width * height > MAX_PIXELS) {
                    throw unsupported();
                }
                boolean[] warning = {false};
                reader.addIIOReadWarningListener((source, message) -> warning[0] = true);
                image = reader.read(0);
                if (image == null || warning[0]) throw unsupported();
            } catch (IOException | IllegalArgumentException malformed) {
                throw unsupported();
            } finally {
                reader.dispose();
            }
        }
        var writers = ImageIO.getImageWritersByFormatName(format);
        if (!writers.hasNext()) throw new IOException("Attachment image writer unavailable");
        var writer = writers.next();
        try (var stream = new MemoryCacheImageOutputStream(output)) {
            writer.setOutput(stream);
            writer.write(null, new IIOImage(image, null, null), writer.getDefaultWriteParam());
        } finally {
            writer.dispose();
        }
    }

    static OutputStream limited(OutputStream output) {
        return new FilterOutputStream(output) {
            private long written;

            private void reserve(int size) {
                if (size > MAX_BYTES - written) throw tooLarge();
                written += size;
            }

            @Override
            public void write(int value) throws IOException {
                reserve(1);
                out.write(value);
            }

            @Override
            public void write(byte[] buffer, int offset, int size) throws IOException {
                reserve(size);
                out.write(buffer, offset, size);
            }
        };
    }

    static ApiFailure unsupported() {
        return new ApiFailure(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "MEDIA_TYPE_UNSUPPORTED",
                "Select a valid JPEG, PNG, or UTF-8 text attachment.");
    }

    private static ApiFailure tooLarge() {
        return new ApiFailure(HttpStatus.PAYLOAD_TOO_LARGE, "FILE_TOO_LARGE", "Attachments are limited to 10 MiB.");
    }
}
