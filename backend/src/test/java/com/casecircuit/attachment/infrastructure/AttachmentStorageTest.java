package com.casecircuit.attachment.infrastructure;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.UUID;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;

import com.casecircuit.common.web.ApiFailure;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AttachmentStorageTest {
    @Test
    void aVerifiedDownloadUsesTheCheckedBytesEvenWhenTheStoredFileChanges() throws Exception {
        String namespace = "test-" + UUID.randomUUID();
        var storage = new AttachmentStorage(namespace);
        String key = UUID.randomUUID().toString();
        byte[] original = "Synthetic text one".getBytes(StandardCharsets.UTF_8);
        byte[] changed = "Synthetic text two".getBytes(StandardCharsets.UTF_8);
        var request = AttachmentFormat.request("example.txt", "text/plain", original.length);
        try {
            var stored = storage.store(key, request, new ByteArrayInputStream(original), original.length);
            var root = Files.isRegularFile(Path.of("backend/pom.xml")) ? Path.of("") : Path.of("..");
            var file = root.resolve(".runtime/attachments").resolve(namespace).resolve(key + ".bin");
            try (var snapshot = storage.verified(key, stored.size(), stored.digest())) {
                Files.write(file, changed);
                assertThat(snapshot.readAllBytes()).isEqualTo(original);
            }
            assertThrows(IOException.class, () -> storage.verified(key, stored.size(), stored.digest()));
        } finally {
            storage.delete(key);
        }
    }

    @Test
    void verifiesIndependentStorageKeysAndRejectsInvalidTextAndWrongChecksums() throws Exception {
        var storage = new AttachmentStorage("test-" + UUID.randomUUID());
        String first = UUID.randomUUID().toString();
        String second = UUID.randomUUID().toString();
        String bad = UUID.randomUUID().toString();
        byte[] one = "Synthetic text one".getBytes(StandardCharsets.UTF_8);
        byte[] two = "Synthetic text two".getBytes(StandardCharsets.UTF_8);
        var request = AttachmentFormat.request("same.txt", "text/plain", one.length);
        try {
            var a = storage.store(first, request, new ByteArrayInputStream(one), one.length);
            var b = storage.store(second, request, new ByteArrayInputStream(two), two.length);
            try (var verified = storage.verified(first, a.size(), a.digest())) {
                assertThat(verified.readAllBytes()).isEqualTo(one);
            }
            try (var verified = storage.verified(second, b.size(), b.digest())) {
                assertThat(verified.readAllBytes()).isEqualTo(two);
            }
            assertThrows(IOException.class, () -> storage.verified(first, a.size(), b.digest()));
            byte[] invalid = {(byte) 0xc0, (byte) 0xaf};
            assertThat(assertThrows(ApiFailure.class,
                    () -> storage.store(bad, request, new ByteArrayInputStream(invalid), invalid.length)).status().value())
                    .isEqualTo(415);
            var files = storage.staleFiles(Instant.now().plusSeconds(1), 16);
            assertThat(files).contains(new AttachmentStorage.Candidate(bad, "upload"));
            storage.delete(new AttachmentStorage.Candidate(bad, "upload"));
        } finally {
            storage.close();
            for (String key : new String[]{first, second, bad}) storage.delete(key);
        }
    }

    @Test
    void preservesSupportedImageDimensionsAndRejectsMismatchedContent() throws Exception {
        var storage = new AttachmentStorage("test-" + UUID.randomUUID());
        String key = UUID.randomUUID().toString();
        String invalid = UUID.randomUUID().toString();
        var image = new BufferedImage(3, 2, BufferedImage.TYPE_INT_RGB);
        var target = new ByteArrayOutputStream();
        try (var output = new MemoryCacheImageOutputStream(target)) {
            assertThat(ImageIO.write(image, "png", output)).isTrue();
        }
        byte[] bytes = target.toByteArray();
        try {
            var request = AttachmentFormat.request("image.png", "image/png", bytes.length);
            var saved = storage.store(key, request, new ByteArrayInputStream(bytes), bytes.length);
            try (var verified = storage.verified(key, saved.size(), saved.digest());
                 var input = new MemoryCacheImageInputStream(verified)) {
                var reader = ImageIO.getImageReaders(input).next();
                try {
                    reader.setInput(input);
                    var decoded = reader.read(0);
                    assertThat(decoded.getWidth()).isEqualTo(3);
                    assertThat(decoded.getHeight()).isEqualTo(2);
                } finally {
                    reader.dispose();
                }
            }
            var wrong = AttachmentFormat.request("image.jpg", "image/jpeg", bytes.length);
            assertThat(assertThrows(ApiFailure.class,
                    () -> storage.store(invalid, wrong, new ByteArrayInputStream(bytes), bytes.length)).status().value())
                    .isEqualTo(415);
        } finally {
            storage.close();
            storage.delete(key);
            storage.delete(invalid);
        }
    }
}
