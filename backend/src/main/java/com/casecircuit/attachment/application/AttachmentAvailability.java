package com.casecircuit.attachment.application;

import com.casecircuit.attachment.infrastructure.AttachmentScanRunner;
import com.casecircuit.common.infrastructure.PhaseTwoConfiguration;
import com.casecircuit.common.web.ApiFailure;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

@Component
@Profile(PhaseTwoConfiguration.PROFILE)
class AttachmentAvailability {
    private final boolean enabled;

    AttachmentAvailability(@Value("${casecircuit.attachments.enabled:false}") boolean configured,
                           AttachmentScanRunner scanner) {
        this.enabled = configured && scanner.hasProvider();
    }

    boolean enabled() { return enabled; }

    void require() {
        if (!enabled) {
            throw new ApiFailure(HttpStatus.SERVICE_UNAVAILABLE, "ATTACHMENTS_DISABLED",
                    "Attachment uploads and downloads are disabled in this environment.");
        }
    }
}
