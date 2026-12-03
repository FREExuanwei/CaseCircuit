package com.casecircuit;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;

import com.casecircuit.sla.application.SlaScheduler;
import org.h2.jdbcx.JdbcDataSource;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** Isolated Edge acceptance launcher. Time control is confined to this test process's stdin. */
public final class PhaseFourBrowserApplication {
    private PhaseFourBrowserApplication() {}

    public static void main(String[] args) throws Exception {
        if (args.length != 1) throw new IllegalArgumentException("Provide the loopback preview origin.");
        URI origin = URI.create(args[0]);
        if (!"http".equals(origin.getScheme()) || !"127.0.0.1".equals(origin.getHost()) || origin.getPort() < 1
                || !origin.toString().equals("http://127.0.0.1:" + origin.getPort())) {
            throw new IllegalArgumentException("Use an HTTP loopback origin with an explicit port.");
        }
        try (var context = new SpringApplicationBuilder(CaseCircuitApplication.class, Settings.class).run(
                "--spring.profiles.active=phase2-test", "--server.address=127.0.0.1", "--server.port=0",
                "--casecircuit.allowed-origins=" + origin, "--casecircuit.registration-enabled=true");
             var terminal = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8))) {
            var clock = context.getBean(BrowserClock.class);
            var scheduler = context.getBean(SlaScheduler.class);
            for (String line; (line = terminal.readLine()) != null; ) {
                String[] parts = line.split(" ", 2);
                long seconds = parts.length == 2 ? Long.parseLong(parts[1]) : 0;
                if (!parts[0].matches("[0-9]{1,4}") || seconds < 0 || seconds > 1_209_600) {
                    throw new IllegalArgumentException("Invalid isolated test clock instruction.");
                }
                clock.advance(seconds);
                scheduler.runOnce();
                System.out.println("CASE_BROWSER_TIME " + parts[0] + " " + clock.instant());
            }
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Settings {
        @Bean
        DataSource database() {
            var database = new JdbcDataSource();
            database.setURL("jdbc:h2:mem:phase4_browser;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE");
            return database;
        }

        @Bean @Primary
        BrowserClock browserClock() { return new BrowserClock(); }
    }

    static class BrowserClock extends Clock {
        private final AtomicReference<Instant> now;

        BrowserClock() { this(Instant.parse("2026-12-02T10:00:00Z")); }
        BrowserClock(Instant start) { now = new AtomicReference<>(start); }

        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(instant(), zone); }
        @Override public Instant instant() { return now.get(); }
        void advance(long seconds) { now.updateAndGet(value -> value.plusSeconds(seconds)); }
    }
}
