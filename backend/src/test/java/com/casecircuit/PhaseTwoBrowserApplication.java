package com.casecircuit;

import java.net.URI;

import javax.sql.DataSource;

import org.h2.jdbcx.JdbcDataSource;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/** Dedicated test-classpath launcher for a loopback browser using real controllers and isolated persistence. */
public class PhaseTwoBrowserApplication {
    public static void main(String[] args) {
        if (args.length != 1) throw new IllegalArgumentException("Provide the loopback preview origin.");
        URI origin = URI.create(args[0]);
        if (!"http".equals(origin.getScheme()) || !"127.0.0.1".equals(origin.getHost()) || origin.getPort() < 1
                || !origin.toString().equals("http://127.0.0.1:" + origin.getPort())) {
            throw new IllegalArgumentException("Use an HTTP loopback origin with an explicit port.");
        }
        new SpringApplicationBuilder(CaseCircuitApplication.class, BrowserDatabase.class).run(
                "--spring.profiles.active=phase2-test",
                "--server.address=127.0.0.1", "--server.port=0",
                "--casecircuit.allowed-origins=" + origin,
                "--casecircuit.registration-enabled=true");
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class BrowserDatabase {
        @Bean
        DataSource dataSource() {
            var database = new JdbcDataSource();
            database.setURL("jdbc:h2:mem:phase2_browser;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE");
            return database;
        }
    }
}
