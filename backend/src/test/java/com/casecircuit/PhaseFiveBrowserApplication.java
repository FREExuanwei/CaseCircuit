package com.casecircuit;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import javax.sql.DataSource;

import com.casecircuit.attachment.SyntheticAttachmentScanner;
import com.casecircuit.attachment.application.AttachmentMaintenance;
import com.casecircuit.notification.application.NotificationDelivery;
import org.h2.jdbcx.JdbcDataSource;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** Browser-only control for durable worker ticks, with no HTTP control or MySQL configuration. */
public final class PhaseFiveBrowserApplication {
    private PhaseFiveBrowserApplication() {}

    public static void main(String[] args) throws Exception {
        if (args.length != 1) throw new IllegalArgumentException("Provide the local preview origin.");
        var origin = URI.create(args[0]);
        if (origin.getPort() < 1 || !origin.toString().equals("http://127.0.0.1:" + origin.getPort())) {
            throw new IllegalArgumentException("Use an HTTP loopback origin with an explicit port.");
        }
        try (var context = new SpringApplicationBuilder(CaseCircuitApplication.class, Settings.class,
                SyntheticAttachmentScanner.class).run(
                "--spring.profiles.active=phase2-test", "--server.address=127.0.0.1", "--server.port=0",
                "--casecircuit.allowed-origins=" + origin, "--casecircuit.registration-enabled=true",
                "--casecircuit.notification.delivery.enabled=false",
                "--casecircuit.attachments.namespace=phase5-browser-" + ProcessHandle.current().pid());
             var input = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8))) {
            var clock = context.getBean(PhaseFourBrowserApplication.BrowserClock.class);
            var notifications = context.getBean(NotificationDelivery.class);
            var attachments = context.getBean(AttachmentMaintenance.class);
            for (String line; (line = input.readLine()) != null; ) {
                String[] fields = line.split(" ", 2);
                long seconds = fields.length == 2 ? Long.parseLong(fields[1]) : 0;
                if (!fields[0].matches("[0-9]{1,4}") || seconds < 0 || seconds > 3600) {
                    throw new IllegalArgumentException("Invalid isolated test instruction.");
                }
                clock.advance(seconds);
                notifications.runOnce();
                attachments.runOnce();
                System.out.println("CASE_BROWSER_TIME " + fields[0] + " " + clock.instant());
            }
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Settings {
        @Bean
        DataSource database() {
            var database = new JdbcDataSource();
            database.setURL("jdbc:h2:mem:phase5_browser;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE");
            return database;
        }

        @Bean @Primary
        PhaseFourBrowserApplication.BrowserClock browserClock() {
            return new PhaseFourBrowserApplication.BrowserClock();
        }
    }
}
