package com.casecircuit.attachment;

import java.nio.charset.StandardCharsets;

import com.casecircuit.attachment.infrastructure.AttachmentScanner;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

@TestConfiguration(proxyBeanMethods = false)
public class SyntheticAttachmentScanner {
    @Bean
    @Primary
    AttachmentScanner syntheticScanner() {
        return input -> {
            var prefix = new String(input.readNBytes(64), StandardCharsets.UTF_8);
            if (prefix.startsWith("[ATTACHMENT-TEST-REJECT]")) return AttachmentScanner.Result.REJECTED;
            if (prefix.startsWith("[ATTACHMENT-TEST-UNAVAILABLE]")) return AttachmentScanner.Result.UNAVAILABLE;
            input.transferTo(java.io.OutputStream.nullOutputStream());
            return AttachmentScanner.Result.CLEAN;
        };
    }
}
