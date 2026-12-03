package com.casecircuit.common.web;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import com.casecircuit.common.infrastructure.PhaseTwoConfiguration;
import com.casecircuit.identity.application.SessionPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

@Component
@Profile(PhaseTwoConfiguration.PROFILE)
public class CursorPage {
    public record Result<T>(List<T> data, Meta meta) {}
    public record Meta(String requestId, String nextCursor, int limit) {}

    private final byte[] secret = new SecureRandom().generateSeed(32);
    private final Clock clock;

    CursorPage(Clock clock) { this.clock = clock; }

    public Request request(HttpServletRequest request, String filters, String cursor, int limit) {
        if (limit < 1 || limit > 100) throw ApiFailure.invalid("Limit must be between 1 and 100.");
        var scope = SessionPrincipal.current().id() + "\n" + request.getServletPath() + "\n" + filters;
        return new Request(RequestIdFilter.getRequestId(request), scope, decode(scope, cursor), limit);
    }

    public final class Request {
        private final String requestId;
        private final String scope;
        private final String after;
        private final int limit;

        private Request(String requestId, String scope, String after, int limit) {
            this.requestId = requestId;
            this.scope = scope;
            this.after = after;
            this.limit = limit;
        }

        public String after() { return after; }
        public UUID afterId() { return after == null ? null : UUID.fromString(after); }
        public int size() { return limit + 1; }

        public <T> Result<T> result(List<T> rows, Function<T, String> key) {
            var page = List.copyOf(rows.subList(0, Math.min(rows.size(), limit)));
            String next = rows.size() > limit ? encode(scope, key.apply(page.getLast())) : null;
            return new Result<>(page, new Meta(requestId, next, limit));
        }
    }

    private String encode(String scope, String after) {
        var encoder = Base64.getUrlEncoder().withoutPadding();
        String payload = encoder.encodeToString((clock.instant().plusSeconds(1800).getEpochSecond()
                + "\n" + after).getBytes(UTF_8));
        return payload + "." + encoder.encodeToString(sign(scope, payload));
    }

    private String decode(String scope, String cursor) {
        if (cursor == null) return null;
        try {
            if (cursor.length() > 400) throw new IllegalArgumentException();
            String[] parts = cursor.split("\\.", -1);
            var decoder = Base64.getUrlDecoder();
            if (parts.length != 2 || !MessageDigest.isEqual(sign(scope, parts[0]), decoder.decode(parts[1]))) {
                throw new IllegalArgumentException();
            }
            String[] content = new String(decoder.decode(parts[0]), UTF_8).split("\n", 2);
            if (content.length != 2 || clock.instant().getEpochSecond() >= Long.parseLong(content[0])) {
                throw new IllegalArgumentException();
            }
            return content[1];
        } catch (IllegalArgumentException e) {
            throw new ApiFailure(HttpStatus.BAD_REQUEST, "INVALID_CURSOR", "Refresh the list to continue.");
        }
    }

    private byte[] sign(String scope, String payload) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return mac.doFinal((scope + "\n" + payload).getBytes(UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
