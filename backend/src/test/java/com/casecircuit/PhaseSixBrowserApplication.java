package com.casecircuit;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;

import com.casecircuit.attachment.application.AttachmentMaintenance;
import com.casecircuit.notification.application.NotificationDelivery;
import com.casecircuit.notification.persistence.NotificationMapper;
import com.casecircuit.sla.application.SlaScheduler;
import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Signature;
import org.apache.ibatis.session.SqlSessionFactory;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.core.env.MapPropertySource;
import tools.jackson.databind.json.JsonMapper;

/** Opt-in, local-only real MySQL browser launcher. Secrets and worker control enter only through stdin. */
public final class PhaseSixBrowserApplication {
    private static final String JDBC = "jdbc:mysql://127.0.0.1:3306/casecircuit_test"
            + "?sslMode=REQUIRED&connectTimeout=5000&socketTimeout=15000&connectionTimeZone=UTC";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private PhaseSixBrowserApplication() {}

    public static void main(String[] args) {
        String stage = "arguments";
        try (var input = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8))) {
            var origin = URI.create(args[0]);
            var project = Path.of("").toRealPath().getParent();
            var run = Path.of(args[1]).toRealPath();
            String suffix = args[2];
            boolean phaseSeven = args.length == 4 && args[3].equals("phase7");
            String phase = phaseSeven ? "7" : "6";
            if ((!phaseSeven && args.length != 3) || origin.getPort() < 1
                    || !origin.toString().equals("http://127.0.0.1:" + origin.getPort())
                    || !run.equals(project.resolve(".integration/phase-" + phase + "-mysql"))
                    || !suffix.matches("[a-f0-9]{8}")) {
                throw new IllegalArgumentException();
            }
            stage = "local-input";
            var secret = JSON.readTree(input.readLine()).path("runtime").asText("");
            if (secret.isBlank()) throw new IllegalArgumentException();
            stage = "application-start";
            try (var context = new SpringApplicationBuilder(CaseCircuitApplication.class, Settings.class)
                    .initializers(ctx -> ctx.getEnvironment().getPropertySources().addFirst(new MapPropertySource(
                            "isolated-browser-datasource", Map.of("spring.datasource.url", JDBC,
                            "spring.datasource.username", "casecircuit_test_runtime", "spring.datasource.password", secret,
                            "spring.liquibase.enabled", "false", "casecircuit.test.phase7", phaseSeven))))
                    .run("--spring.profiles.active=mysql", "--server.address=127.0.0.1", "--server.port=0",
                            "--casecircuit.allowed-origins=" + origin, "--casecircuit.registration-enabled=true",
                            "--server.servlet.session.cookie.secure=false", "--server.servlet.session.cookie.name=CASE6_" + suffix,
                            "--casecircuit.notification.delivery.enabled=false", "--casecircuit.sla.scheduler.enabled=false",
                            "--casecircuit.attachments.scheduler.enabled=false", "--casecircuit.attachments.namespace=phase" + phase + "-" + suffix,
                            "--spring.main.banner-mode=off", "--logging.level.root=OFF")) {
                stage = "application-tls";
                var db = context.getBean(DataSource.class);
                verifyConnection(db, run);
                System.out.println("CASE_BROWSER_PORT " + ((WebServerApplicationContext) context).getWebServer().getPort());

                var clock = context.getBean(PhaseFourBrowserApplication.BrowserClock.class);
                var notifications = context.getBean(NotificationDelivery.class);
                var attachments = context.getBean(AttachmentMaintenance.class);
                var sla = context.getBean(SlaScheduler.class);
                var reliability = context.getBean(PhaseSevenReliability.class);
                for (String line; (line = input.readLine()) != null; ) {
                    String[] fields = line.split(" ");
                    if (!fields[0].matches("[0-9]{1,4}")) throw new IllegalArgumentException();
                    stage = "scope-guard";
                    switch (fields[1]) {
                        case "tick", "parallel-delivery" -> {
                            if (fields.length != 3) throw new IllegalArgumentException();
                            int seconds = Integer.parseInt(fields[2]);
                            if (seconds < 0 || seconds > 3600) throw new IllegalArgumentException();
                            clock.advance(seconds);
                            ensureFixtureScope(db, phase, suffix, clock.instant());
                            stage = "durable-workers";
                            if (fields[1].equals("parallel-delivery")) {
                                try (var executor = Executors.newFixedThreadPool(2)) {
                                    var first = executor.submit(notifications::runOnce);
                                    var second = executor.submit(notifications::runOnce);
                                    System.out.println("CASE_DELIVERY " + first.get() + " " + second.get());
                                }
                            } else {
                                notifications.runOnce();
                                attachments.runOnce();
                                sla.runOnce();
                            }
                        }
                        case "plans" -> {
                            if (fields.length != 6) throw new IllegalArgumentException();
                            stage = "mysql-explain";
                            explain(context.getBean(SqlSessionFactory.class), db, run, suffix,
                                    UUID.fromString(fields[2]), UUID.fromString(fields[3]),
                                    UUID.fromString(fields[4]), UUID.fromString(fields[5]), clock.instant());
                        }
                        case "outbox-failure" -> {
                            if (fields.length != 3) throw new IllegalArgumentException();
                            UUID ticket = UUID.fromString(fields[2]);
                            verifyFixtureTicket(db, phase, suffix, ticket);
                            context.getBean(OutboxFailure.class).armed.set(ticket);
                        }
                        case "cross-tenant-fk" -> {
                            if (fields.length != 4) throw new IllegalArgumentException();
                            stage = "cross-tenant-fk";
                            UUID ticket = UUID.fromString(fields[2]);
                            verifyFixtureTicket(db, phase, suffix, ticket);
                            verifyCrossTenantForeignKey(db, phase, suffix, ticket, UUID.fromString(fields[3]), run);
                        }
                        default -> {
                            if (!phaseSeven) throw new IllegalArgumentException();
                            stage = "phase7-fixture-reliability";
                            if (fields[1].equals("scan-hold") || fields[1].equals("outbox")
                                    || fields[1].equals("outbox-hold") || fields[1].equals("crash-delivery")) {
                                ensureFixtureScope(db, phase, suffix, clock.instant());
                            }
                            if (fields[1].equals("crash-delivery") || fields[1].equals("counts")) {
                                verifyFixtureTicket(db, phase, suffix, UUID.fromString(fields[2]));
                            }
                            reliability.run(fields, db, clock, sla, notifications);
                        }
                    }
                    System.out.println("CASE_BROWSER_TIME " + fields[0] + " " + clock.instant());
                }
            }
        } catch (Exception error) {
            System.out.println("STOP browser-app " + stage + " " + error.getClass().getSimpleName());
            System.exit(1);
        }
    }

    private static void verifyConnection(DataSource db, Path run) throws Exception {
        try (var connection = db.getConnection(); var statement = connection.createStatement()) {
            var endpoint = new LinkedHashMap<String, Object>();
            try (var row = statement.executeQuery("SELECT VERSION(), DATABASE(), CURRENT_USER(), @@port,"
                    + " @@session.transaction_isolation, @@session.time_zone")) {
                if (!row.next() || !"9.7.2".equals(row.getString(1)) || !"casecircuit_test".equals(row.getString(2))
                        || !"casecircuit_test_runtime@127.0.0.1".equals(row.getString(3)) || row.getInt(4) != 3306
                        || !"READ-COMMITTED".equals(row.getString(5)) || !"+00:00".equals(row.getString(6))) {
                    throw new IllegalStateException();
                }
                endpoint.put("server", row.getString(1));
                endpoint.put("database", row.getString(2));
                endpoint.put("account", row.getString(3));
                endpoint.put("port", row.getInt(4));
                endpoint.put("isolation", row.getString(5));
                endpoint.put("timeZone", row.getString(6));
            }
            try (var row = statement.executeQuery("SHOW SESSION STATUS LIKE 'Ssl_cipher'")) {
                if (!row.next() || row.getString(2).isBlank()) throw new IllegalStateException();
                endpoint.put("cipher", row.getString(2));
            }
            var driver = connection.getMetaData().getDriverVersion();
            if (!driver.contains("26.10.0")) throw new IllegalStateException();
            endpoint.put("driver", driver);
            JSON.writerWithDefaultPrettyPrinter().writeValue(run.resolve("application-tls.json").toFile(), endpoint);
        }
    }

    private static void ensureFixtureScope(DataSource db, String phase, String suffix, Instant now) throws Exception {
        try (var connection = db.getConnection()) {
            for (String due : new String[]{"notification_outbox WHERE status='PENDING' AND available_at<=?",
                    "ticket_sla_cycles WHERE ended_at IS NULL AND next_check_at<=?",
                    "ticket_attachments WHERE (LEAST(COALESCE(scan_due_at,cleanup_due_at),"
                            + "COALESCE(cleanup_due_at,scan_due_at)))<=?"}) {
                try (var query = connection.prepareStatement("SELECT COUNT(*) FROM " + due
                        + " AND tenant_id NOT IN (SELECT id FROM tenants WHERE slug IN (?,?))")) {
                    query.setObject(1, LocalDateTime.ofInstant(now, ZoneOffset.UTC));
                    query.setString(2, "p" + phase + "-north-" + suffix);
                    query.setString(3, "p" + phase + "-blue-" + suffix);
                    try (var rows = query.executeQuery()) {
                        if (!rows.next() || rows.getLong(1) != 0) throw new IllegalStateException();
                    }
                }
            }
        }
    }

    private static void verifyFixtureTicket(DataSource db, String phase, String suffix, UUID ticket) throws Exception {
        try (var connection = db.getConnection();
             var query = connection.prepareStatement("SELECT COUNT(*) FROM tickets t JOIN tenants a ON a.id=t.tenant_id"
                     + " WHERE a.slug=? AND t.id=?")) {
            query.setString(1, "p" + phase + "-north-" + suffix);
            query.setBytes(2, binary(ticket));
            try (var row = query.executeQuery()) {
                if (!row.next() || row.getInt(1) != 1) throw new IllegalStateException();
            }
        }
    }

    private static void verifyCrossTenantForeignKey(DataSource db, String phase, String suffix, UUID ticket, UUID blueMember,
                                                    Path run) throws Exception {
        try (var connection = db.getConnection()) {
            connection.setAutoCommit(false);
            UUID probe = UUID.randomUUID();
            int affected;
            try (var query = connection.prepareStatement("""
                    INSERT INTO ticket_comments (id,tenant_id,ticket_id,author_member_id,body,visibility,created_at)
                    SELECT ?, m.tenant_id, ?, m.id, 'Synthetic foreign key check', 'PUBLIC', UTC_TIMESTAMP(6)
                    FROM tenant_memberships m JOIN tenants b ON b.id=m.tenant_id WHERE b.slug=? AND m.id=?
                    """)) {
                query.setBytes(1, binary(probe));
                query.setBytes(2, binary(ticket));
                query.setString(3, "p" + phase + "-blue-" + suffix);
                query.setBytes(4, binary(blueMember));
                affected = query.executeUpdate();
            } catch (SQLException failure) {
                if (!"23000".equals(failure.getSQLState()) || failure.getErrorCode() != 1452
                        || !failure.getMessage().contains("fk_ticket_comments_ticket")) throw failure;
                affected = -1;
            } finally {
                connection.rollback();
            }
            if (affected != -1) throw new IllegalStateException();
            JSON.writeValue(run.resolve("cross-tenant-fk.json").toFile(),
                    Map.of("result", "expected foreign key rejection", "sqlState", "23000", "mysqlCode", 1452,
                            "constraint", "fk_ticket_comments_ticket", "rolledBack", true));
        }
    }

    private static void explain(SqlSessionFactory sessions, DataSource db, Path run, String suffix, UUID tenant,
                                UUID ticket, UUID member, UUID category, Instant now) throws Exception {
        var plans = new LinkedHashMap<String, Object>();
        var params = new LinkedHashMap<String, Object>();
        LocalDateTime utc = LocalDateTime.ofInstant(now, ZoneOffset.UTC);
        params.putAll(Map.of("tenantId", tenant, "ticketId", ticket, "memberId", member, "membershipId", member,
                "scope", "queue", "size", 20, "sort", "updatedAtDesc", "now", utc,
                "fromUtc", utc.minusDays(1), "toUtc", utc.plusDays(1)));
        params.putAll(Map.of("submittedOnly", true, "archived", false, "readInternal", true, "manages", true, "internal", true));
        var configuration = sessions.getConfiguration();
        try (Connection connection = db.getConnection()) {
            try (var guard = connection.prepareStatement("SELECT id FROM tenants WHERE slug=?")) {
                guard.setString(1, "p6-north-" + suffix);
                try (var row = guard.executeQuery()) {
                    if (!row.next() || !java.util.Arrays.equals(row.getBytes(1), binary(tenant))) throw new IllegalStateException();
                }
            }
            for (String mapped : new String[]{"ticket.persistence.TicketMapper.list", "ticket.persistence.TicketMapper.history",
                    "sla.persistence.SlaMapper.due", "notification.persistence.NotificationMapper.due",
                    "notification.persistence.NotificationMapper.unreadCount", "notification.persistence.NotificationMapper.list",
                    "attachment.persistence.AttachmentMapper.list", "analytics.persistence.AnalyticsMapper.volume"}) {
                if (mapped.startsWith("analytics.")) params.put("categoryId", category);
                addPlan(connection, configuration, mapped, params, plans);
            }
            params.put("slaAsOf", utc);
            params.put("slaRisk", "AT_RISK");
            params.put("sort", "slaDueAsc");
            addPlan(connection, configuration, "ticket.persistence.TicketMapper.list", params, plans);
        }
        JSON.writerWithDefaultPrettyPrinter().writeValue(run.resolve("explain.json").toFile(), plans);
    }

    private static byte[] binary(UUID id) {
        return java.nio.ByteBuffer.allocate(16).putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).array();
    }

    private static void addPlan(Connection connection, org.apache.ibatis.session.Configuration configuration,
                                String mapped, Map<String, Object> params, Map<String, Object> plans) throws Exception {
        var statement = configuration.getMappedStatement("com.casecircuit." + mapped);
        var bound = statement.getBoundSql(params);
        var sql = bound.getSql().stripLeading();
        if (!sql.startsWith("SELECT ") && !sql.startsWith("WITH ")) throw new IllegalStateException();
        try (var query = connection.prepareStatement("EXPLAIN FORMAT=JSON " + sql)) {
            configuration.newParameterHandler(statement, params, bound).setParameters(query);
            try (var row = query.executeQuery()) {
                if (!row.next()) throw new IllegalStateException();
                plans.put(mapped + (params.containsKey("slaAsOf") ? " (SLA risk)" : ""), JSON.readTree(row.getString(1)));
            }
        }
    }

    @Intercepts(@Signature(type = Executor.class, method = "update", args = {MappedStatement.class, Object.class}))
    static final class OutboxFailure implements Interceptor {
        private final AtomicReference<UUID> armed = new AtomicReference<>();

        @Override
        public Object intercept(Invocation invocation) throws Throwable {
            var result = invocation.proceed();
            if (invocation.getArgs()[0] instanceof MappedStatement statement
                    && statement.getId().equals(NotificationMapper.class.getName() + ".enqueue")
                    && invocation.getArgs()[1] instanceof NotificationMapper.Outbox event) {
                UUID target = armed.get();
                if (event.ticketId().equals(target) && armed.compareAndSet(target, null)) {
                    throw new IllegalStateException("Phase 6 synthetic outbox failure after insert");
                }
            }
            return result;
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Settings {
        @Bean @Primary
        PhaseFourBrowserApplication.BrowserClock browserClock(
                @org.springframework.beans.factory.annotation.Value("${casecircuit.test.phase7:false}") boolean phaseSeven) {
            return phaseSeven
                    ? new PhaseFourBrowserApplication.BrowserClock(Instant.parse("2026-12-01T10:00:00Z"))
                    : new PhaseFourBrowserApplication.BrowserClock();
        }

        @Bean
        OutboxFailure outboxFailure() { return new OutboxFailure(); }

        @Bean
        PhaseSevenReliability phaseSevenReliability() { return new PhaseSevenReliability(); }
    }
}
