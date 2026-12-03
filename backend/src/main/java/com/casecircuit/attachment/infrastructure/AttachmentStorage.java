package com.casecircuit.attachment.infrastructure;

import java.io.ByteArrayInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.DirectoryStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

import com.casecircuit.common.infrastructure.PhaseTwoConfiguration;
import com.casecircuit.common.web.ApiFailure;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

@Component
@Profile(PhaseTwoConfiguration.PROFILE)
public class AttachmentStorage {
    private static final String KEY = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";
    private static final Pattern MANAGED = Pattern.compile("(" + KEY + ")\\.(upload|image|bin)");
    private static final byte[] PNG_END = {0, 0, 0, 0, 73, 69, 78, 68, (byte) 0xae, 66, 96, (byte) 0x82};
    private static final byte[] JPEG_END = {(byte) 0xff, (byte) 0xd9};

    public record Stored(long size, byte[] digest) {}
    public record Candidate(String key, String extension) {}

    private final String namespace;
    private final Semaphore snapshots = new Semaphore(8);
    private DirectoryStream<Path> reconciliation;
    private Iterator<Path> entries;

    AttachmentStorage(@Value("${casecircuit.attachments.namespace:live}") String namespace) {
        if (!namespace.matches("[a-z][a-z0-9-]{0,63}")) throw new IllegalArgumentException("Invalid attachment storage namespace");
        this.namespace = namespace;
    }

    public Stored store(String key, AttachmentFormat.Request request, InputStream content, long expected) throws IOException {
        Path raw = file(key, "upload");
        try (var channel = create(raw); var output = AttachmentFormat.limited(Channels.newOutputStream(channel))) {
            if (content.transferTo(output) != expected) throw new IOException("Attachment upload changed length");
        }
        Path stored = file(key, "bin");
        if (request.family().equals("plain")) {
            try (var input = Channels.newInputStream(read(raw))) {
                AttachmentFormat.text(input);
            }
            Files.move(raw, stored);
        } else {
            Path sanitized = file(key, "image");
            try (var source = read(raw)) {
                verifyImageEnd(source, request.family().equals("png") ? PNG_END : JPEG_END);
                try (var target = create(sanitized); var input = Channels.newInputStream(source);
                     var output = AttachmentFormat.limited(Channels.newOutputStream(target))) {
                    AttachmentFormat.image(input, request.family(), output);
                }
            }
            Files.move(sanitized, stored);
            remove(raw);
        }
        try (var channel = read(stored)) {
            return new Stored(channel.size(), digest(channel));
        }
    }

    public InputStream verified(String key, long size, byte[] checksum) throws IOException {
        if (!snapshots.tryAcquire()) {
            throw new ApiFailure(HttpStatus.SERVICE_UNAVAILABLE, "ATTACHMENT_STORAGE_BUSY", "Retry the attachment operation shortly.");
        }
        try (var channel = read(file(key, "bin"))) {
            checkMetadata(channel, size, checksum);
            byte[] snapshot = new byte[(int) size];
            var target = ByteBuffer.wrap(snapshot);
            while (target.hasRemaining() && channel.read(target) > 0) { }
            if (target.hasRemaining() || size != channel.size() || !MessageDigest.isEqual(checksum, sha256().digest(snapshot))) {
                throw integrityFailure();
            }
            return new FilterInputStream(new ByteArrayInputStream(snapshot)) {
                private final AtomicBoolean closed = new AtomicBoolean();

                @Override
                public void close() throws IOException {
                    if (closed.compareAndSet(false, true)) {
                        try { super.close(); }
                        finally {
                            in = InputStream.nullInputStream();
                            snapshots.release();
                        }
                    }
                }
            };
        } catch (IOException | RuntimeException failure) {
            snapshots.release();
            throw failure;
        }
    }

    public void checkUnchanged(String key, long size, byte[] checksum) throws IOException {
        try (var channel = read(file(key, "bin"))) {
            checkMetadata(channel, size, checksum);
            if (!MessageDigest.isEqual(checksum, digest(channel))) throw integrityFailure();
        }
    }

    private static void checkMetadata(FileChannel channel, long size, byte[] checksum) throws IOException {
        if (checksum == null || size <= 0 || size > AttachmentFormat.MAX_BYTES || size != channel.size()) throw integrityFailure();
    }

    private static IOException integrityFailure() { return new IOException("Attachment content integrity check failed"); }

    public void delete(String key) throws IOException {
        for (String extension : List.of("upload", "image", "bin")) remove(file(key, extension));
    }

    public void delete(Candidate candidate) throws IOException {
        remove(file(candidate.key(), candidate.extension()));
    }

    public synchronized List<Candidate> staleFiles(Instant cutoff, int limit) throws IOException {
        if (reconciliation == null) {
            reconciliation = Files.newDirectoryStream(directory());
            entries = reconciliation.iterator();
        }
        var stale = new ArrayList<Candidate>();
        for (int inspected = 0; inspected < limit; inspected++) {
            if (!entries.hasNext()) {
                close();
                break;
            }
            Path path = entries.next();
            var match = MANAGED.matcher(path.getFileName().toString());
            if (!match.matches()) continue;
            try {
                var attrs = attributes(path);
                if (attrs.isRegularFile() && !attrs.isSymbolicLink() && !attrs.isOther()
                        && attrs.lastModifiedTime().toInstant().isBefore(cutoff)) {
                    stale.add(new Candidate(match.group(1), match.group(2)));
                }
            } catch (NoSuchFileException moved) {
                // An upload or cleanup completed concurrently.
            }
        }
        return stale;
    }

    @PreDestroy
    synchronized void close() throws IOException {
        if (reconciliation == null) return;
        var prior = reconciliation;
        entries = null;
        reconciliation = null;
        prior.close();
    }

    private Path file(String key, String extension) throws IOException {
        String name = key + '.' + extension;
        if (!MANAGED.matcher(name).matches()) throw new IOException("Invalid attachment storage key");
        return directory().resolve(name);
    }

    private Path directory() throws IOException {
        Path project = Path.of("").toAbsolutePath().normalize();
        while (project != null && !Files.isRegularFile(project.resolve("backend/pom.xml"), LinkOption.NOFOLLOW_LINKS)) {
            project = project.getParent();
        }
        if (project == null || !project.equals(project.toRealPath())) throw new IOException("Attachment storage root unavailable");
        return privateChild(privateChild(privateChild(project, ".runtime"), "attachments"), namespace);
    }

    private static Path privateChild(Path parent, String directory) throws IOException {
        Path path = parent.resolve(directory);
        try {
            if (Files.getFileStore(parent).supportsFileAttributeView("posix")) {
                Files.createDirectory(path, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
            } else {
                Files.createDirectory(path);
            }
        } catch (FileAlreadyExistsException existing) {
            // Validate the existing directory, including its resolved target.
        }
        var attrs = attributes(path);
        if (!attrs.isDirectory() || attrs.isSymbolicLink() || attrs.isOther() || !path.equals(path.toRealPath())) {
            throw new IOException("Attachment storage directory is unavailable");
        }
        return path;
    }

    private static FileChannel create(Path path) throws IOException {
        return FileChannel.open(path, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
    }

    private static FileChannel read(Path path) throws IOException {
        if (!attributes(path).isRegularFile()) throw new IOException("Attachment storage entry is not a file");
        return FileChannel.open(path, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS);
    }

    private static void remove(Path path) throws IOException {
        try {
            if (!attributes(path).isRegularFile()) throw new IOException("Attachment storage entry is not a file");
            Files.deleteIfExists(path);
        } catch (NoSuchFileException alreadyRemoved) {
            // File cleanup is idempotent.
        }
    }

    private static BasicFileAttributes attributes(Path path) throws IOException {
        return Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
    }

    private static void verifyImageEnd(FileChannel input, byte[] trailer) throws IOException {
        if (input.size() < trailer.length) throw AttachmentFormat.unsupported();
        input.position(input.size() - trailer.length);
        var bytes = ByteBuffer.allocate(trailer.length);
        while (bytes.hasRemaining() && input.read(bytes) >= 0) { }
        if (!Arrays.equals(bytes.array(), trailer)) throw AttachmentFormat.unsupported();
        input.position(0);
    }

    private static byte[] digest(FileChannel input) throws IOException {
        var digest = sha256();
        long size = 0;
        var buffer = ByteBuffer.allocate(8192);
        int count;
        while ((count = input.read(buffer)) > 0) {
            size += count;
            if (size > AttachmentFormat.MAX_BYTES) throw new IOException("Attachment storage entry exceeds its limit");
            buffer.flip();
            digest.update(buffer);
            buffer.clear();
        }
        return digest.digest();
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }
}
