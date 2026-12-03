package com.casecircuit.common.infrastructure;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Locale;
import java.util.UUID;

import com.casecircuit.common.web.ApiFailure;

public final class Input {
    private Input() {}

    public static String email(String raw) {
        String email = raw.strip().toLowerCase(Locale.ROOT);
        if (email.length() > 254 || !email.matches("[!-~]+@[!-~]+") || email.indexOf('@') != email.lastIndexOf('@')) {
            throw ApiFailure.invalid("Provide a valid email address.");
        }
        return email;
    }

    public static UUID uuid(String raw) {
        try {
            UUID id = UUID.fromString(raw);
            if (id.toString().equalsIgnoreCase(raw)) return id;
        } catch (IllegalArgumentException ignored) {
            // Reject shortened UUID spellings as well.
        }
        throw ApiFailure.invalid("Provide a valid resource ID.");
    }

    public static LocalDateTime utcNow(Clock clock) {
        return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
    }

    public static void state(String state) {
        if (state != null && !state.equals("ACTIVE") && !state.equals("DISABLED")) {
            throw ApiFailure.invalid("Use ACTIVE or DISABLED.");
        }
    }
}
