package com.casecircuit.attachment.infrastructure;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import static com.casecircuit.attachment.infrastructure.AttachmentScanner.Result.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AttachmentScanRunnerTest {
    private static final byte[] CONTENT = "Synthetic attachment for scanner tests".getBytes(StandardCharsets.UTF_8);

    @Test
    void explicitSuccessRequiresTheScannerToConsumeTheEntireSnapshot() {
        assertThat(scan(input -> {
            input.transferTo(OutputStream.nullOutputStream());
            return CLEAN;
        })).isEqualTo(CLEAN);
        assertThat(scan(input -> {
            input.read();
            return CLEAN;
        })).isEqualTo(UNAVAILABLE);
        assertThat(scan(input -> REJECTED)).isEqualTo(REJECTED);
        assertThat(scan(input -> { throw new IOException("Synthetic scan failure"); })).isEqualTo(UNAVAILABLE);
        assertThat(scan(null)).isEqualTo(UNAVAILABLE);
    }

    @Test
    void timeoutLeavesAnUnresponsiveScannerUnavailableAndPreventsOverlappingWork() throws Exception {
        var interrupted = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var runner = new AttachmentScanRunner(input -> {
            try {
                release.await();
            } catch (InterruptedException failure) {
                interrupted.countDown();
                try { release.await(); }
                catch (InterruptedException closing) { Thread.currentThread().interrupt(); }
            }
            return CLEAN;
        }, 100);
        try {
            assertThat(runner.scan(new ByteArrayInputStream(CONTENT), CONTENT.length)).isEqualTo(UNAVAILABLE);
            assertThat(interrupted.await(3, TimeUnit.SECONDS)).isTrue();
            assertThat(runner.scan(new ByteArrayInputStream(CONTENT), CONTENT.length)).isEqualTo(UNAVAILABLE);
        } finally {
            release.countDown();
            runner.stop();
        }
    }

    @Test
    void rejectsTimeoutConfigurationOutsideTheScanLeaseBudget() {
        assertThatThrownBy(() -> new AttachmentScanRunner((AttachmentScanner) null, 60_001))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static AttachmentScanner.Result scan(AttachmentScanner provider) {
        var runner = new AttachmentScanRunner(provider, 1000);
        try { return runner.scan(new ByteArrayInputStream(CONTENT), CONTENT.length); }
        finally { runner.stop(); }
    }
}
