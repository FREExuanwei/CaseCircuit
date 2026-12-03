package com.casecircuit.identity.application;

import java.time.Clock;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Semaphore;

import com.casecircuit.common.infrastructure.PhaseTwoConfiguration;
import com.casecircuit.common.web.ApiFailure;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

@Component
@Profile(PhaseTwoConfiguration.PROFILE)
class AuthRateLimiter {
    private final Clock clock;
    private final Map<String, Integer> counts = new HashMap<>();
    private final Semaphore passwordWorkers = new Semaphore(4);
    private long window = Long.MIN_VALUE;

    AuthRateLimiter(Clock clock) {
        this.clock = clock;
    }

    synchronized void check(String action, String ip, String email) {
        long minute = Math.floorDiv(clock.instant().getEpochSecond(), 60);
        if (minute != window) {
            window = minute;
            counts.clear();
        }
        consume("global", 240);
        consume(action + ":ip:" + ip, action.equals("register") ? 12 : 40);
        consume(action + ":account:" + email, action.equals("register") ? 4 : 8);
    }

    private void consume(String key, int limit) {
        int count = counts.getOrDefault(key, 0);
        if (count >= limit) throw limited();
        counts.put(key, count + 1);
    }

    <T> T hash(java.util.function.Supplier<T> operation) {
        if (!passwordWorkers.tryAcquire()) throw limited();
        try {
            return operation.get();
        } finally {
            passwordWorkers.release();
        }
    }

    private ApiFailure limited() {
        return new ApiFailure(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED", "Try again in one minute.");
    }
}
