package com.casecircuit.attachment.infrastructure;

import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

import com.casecircuit.attachment.infrastructure.AttachmentScanner.Result;
import com.casecircuit.common.infrastructure.PhaseTwoConfiguration;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile(PhaseTwoConfiguration.PROFILE)
public final class AttachmentScanRunner {
    private final AttachmentScanner scanner;
    private final long timeoutMillis;
    // One admitted operation prevents a provider ignoring interruptions from accumulating jobs or threads.
    private final Semaphore worker = new Semaphore(1);
    private final ThreadPoolExecutor executor = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(1), Thread.ofVirtual().name("casecircuit-attachment-scan-", 0).factory());

    @Autowired
    AttachmentScanRunner(ObjectProvider<AttachmentScanner> provider,
                         @Value("${casecircuit.attachments.scanner.timeout-millis:10000}") long timeoutMillis) {
        this(provider.getIfAvailable(), timeoutMillis);
    }

    AttachmentScanRunner(AttachmentScanner scanner, long timeoutMillis) {
        if (timeoutMillis < 50 || timeoutMillis > 60_000) {
            throw new IllegalArgumentException("Attachment scanner timeout must be 50–60000 milliseconds.");
        }
        this.scanner = scanner;
        this.timeoutMillis = timeoutMillis;
    }

    public boolean hasProvider() { return scanner != null; }

    public Result scan(InputStream content, long expectedBytes) {
        if (scanner == null || expectedBytes <= 0 || expectedBytes > AttachmentFormat.MAX_BYTES) return Result.UNAVAILABLE;
        if (!worker.tryAcquire()) return Result.UNAVAILABLE;
        var tracked = new TrackedInput(content);
        var started = new AtomicBoolean();
        var scan = new FutureTask<>(() -> {
            started.set(true);
            try {
                var result = scanner.scan(tracked);
                if (result == Result.REJECTED) return Result.REJECTED;
                return result == Result.CLEAN && tracked.bytesRead == expectedBytes ? Result.CLEAN : Result.UNAVAILABLE;
            } finally {
                worker.release();
            }
        });
        try {
            executor.execute(() -> {
                try { scan.run(); }
                finally { if (!started.get()) worker.release(); }
            });
        } catch (RejectedExecutionException failure) {
            worker.release();
            return Result.UNAVAILABLE;
        }
        try {
            return scan.get(timeoutMillis, TimeUnit.MILLISECONDS);
        } catch (TimeoutException failure) {
            scan.cancel(true);
            return Result.UNAVAILABLE;
        } catch (InterruptedException failure) {
            scan.cancel(true);
            Thread.currentThread().interrupt();
            return Result.UNAVAILABLE;
        } catch (ExecutionException failure) {
            return Result.UNAVAILABLE;
        }
    }

    @PreDestroy
    void stop() { executor.shutdownNow(); }

    private static final class TrackedInput extends InputStream {
        private final InputStream content;
        private long bytesRead;

        TrackedInput(InputStream content) { this.content = content; }

        @Override
        public int read() throws IOException {
            var value = content.read();
            if (value >= 0) bytesRead++;
            return value;
        }

        @Override
        public int read(byte[] bytes, int offset, int length) throws IOException {
            int count = content.read(bytes, offset, length);
            if (count > 0) bytesRead += count;
            return count;
        }

        @Override
        public long skip(long count) { return 0; }
    }
}
