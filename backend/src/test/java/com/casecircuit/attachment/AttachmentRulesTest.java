package com.casecircuit.attachment;

import com.casecircuit.attachment.infrastructure.AttachmentFormat;
import com.casecircuit.common.web.ApiFailure;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AttachmentRulesTest {
    @Test
    void permitsApprovedTextNameAndRejectsUnsafeNamesAndWrongDeclaredMedia() {
        assertThat(AttachmentFormat.request("Résumé.txt", "text/plain;charset=UTF-8", 16).displayName())
                .isEqualTo("Résumé.txt");
        assertThat(assertThrows(ApiFailure.class, () -> AttachmentFormat.request("../report.txt", "text/plain", 16))
                .status().value()).isEqualTo(400);
        assertThat(assertThrows(ApiFailure.class, () -> AttachmentFormat.request("CON.txt", "text/plain", 16))
                .status().value()).isEqualTo(400);
        assertThat(assertThrows(ApiFailure.class, () -> AttachmentFormat.request("report.txt", "image/png", 16))
                .status().value()).isEqualTo(415);
        assertThat(assertThrows(ApiFailure.class, () -> AttachmentFormat.request("report.txt", "text/plain",
                AttachmentFormat.MAX_BYTES + 1)).status().value()).isEqualTo(413);
    }
}
