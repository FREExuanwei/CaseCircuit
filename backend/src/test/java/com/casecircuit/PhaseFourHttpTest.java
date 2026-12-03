package com.casecircuit;

import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

import com.casecircuit.common.infrastructure.UuidBinaryTypeHandler;
import com.casecircuit.identity.application.IdentityService;
import com.casecircuit.sla.application.SlaScheduler;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"casecircuit.registration-enabled=false"})
@ActiveProfiles("phase2-test")
@Import(PhaseFourHttpTest.Database.class)
class PhaseFourHttpTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String PASSWORD = "Synthetic SLA test phrase 26";
    private static final String ORIGIN = "http://127.0.0.1:5173";

    @LocalServerPort int port;
    @Autowired IdentityService identities;
    @Autowired PhaseTwoHttpTest.TestClock clock;
    @Autowired JdbcTemplate jdbc;
    @Autowired SlaScheduler scheduler;

    @BeforeEach
    void advanceRateLimitWindow() { clock.advanceSeconds(61); }

    @Test
    void responseUsesOnlyAssignedAgentAndWaitingRequesterPausesResolutionAcrossReopen() throws Exception {
        var f = new Fixture();
        String ticket = f.ticket();
        var submitted = cycle(f.owner, ticket);
        assertThat(submitted.path("response").path("budgetMinutes").asInt()).isEqualTo(10);
        assertThat(submitted.path("resolution").path("budgetMinutes").asInt()).isEqualTo(60);
        f.assign(ticket);
        command(f.agent, ticket, "START", null, null, 200);

        comment(f.agent, ticket, "INTERNAL", "Synthetic note");
        comment(f.requester, ticket, "PUBLIC", "Synthetic requester reply");
        assertThat(cycle(f.requester, ticket).path("response").path("completedAt").isNull()).isTrue();
        clock.advanceSeconds(300);
        var first = comment(f.agent, ticket, "PUBLIC", "Synthetic agent response");
        var response = cycle(f.requester, ticket).path("response");
        assertThat(response.path("completedAt").isTextual()).isTrue();
        clock.advanceSeconds(300);
        comment(f.agent, ticket, "PUBLIC", "Synthetic second response");
        assertThat(cycle(f.requester, ticket).path("response")).isEqualTo(response);
        assertThat(first.path("body").asText()).isEqualTo("Synthetic agent response");

        assertThat(command(f.requester, ticket, "WAIT", "Permission check", "WAITING_REQUESTER", 403)).isNotNull();
        command(f.agent, ticket, "WAIT", "External system", "WAITING_EXTERNAL", 200);
        assertThat(cycle(f.requester, ticket).path("resolution").path("pausedAt").isNull()).isTrue();
        command(f.agent, ticket, "RESUME", null, null, 200);
        command(f.agent, ticket, "WAIT", "Please provide a synthetic detail", "WAITING_REQUESTER", 200);
        var paused = cycle(f.requester, ticket).path("resolution");
        assertThat(paused.path("pausedAt").isTextual()).isTrue();
        assertThat(paused.path("workSeconds").asLong()).isEqualTo(600);
        long remaining = paused.path("remainingSeconds").asLong();
        clock.advanceSeconds(10_800);
        assertThat(cycle(f.requester, ticket).path("resolution").path("remainingSeconds").asLong()).isEqualTo(remaining);
        comment(f.requester, ticket, "PUBLIC", "Synthetic clarification");
        assertThat(data(f.requester.get(ticket), 200).path("status").asText()).isEqualTo("PENDING");
        command(f.agent, ticket, "RESUME", null, null, 200);
        var resumed = cycle(f.requester, ticket).path("resolution");
        assertThat(resumed.path("pausedAt").isNull()).isTrue();
        assertThat(Instant.parse(resumed.path("dueAt").asText())).isEqualTo(clock.instant().plusSeconds(remaining));

        command(f.agent, ticket, "RESOLVE", "Synthetic fix applied", null, 200);
        command(f.requester, ticket, "CLOSE", null, null, 200);
        var closed = cycle(f.requester, ticket);
        assertThat(closed.path("resolution").path("result").asText()).isEqualTo("MET");
        assertThat(command(f.agent, ticket, "REOPEN", "Not authorized to reopen", null, 403)).isNotNull();
        var reopened = command(f.requester, ticket, "REOPEN", "Synthetic recurrence", null, 200);
        assertThat(reopened.path("assigneeMembershipId").isNull()).isTrue();
        assertThat(reopened.path("cycleNo").asInt()).isEqualTo(2);
        var history = data(f.requester.get(ticket + "/sla"), 200);
        var newest = fromCycle(history, 2);
        assertThat(newest.path("response").isNull()).isTrue();
        assertThat(fromCycle(history, 1)).isEqualTo(closed);
        assertThat(f.agent.get(ticket).statusCode()).isEqualTo(404);
        assertThat(data(f.owner.get(ticket + "/assignments"), 200).get(0).path("endedAt").isTextual()).isTrue();
    }

    @Test
    void scopingSnapshotAndConfigurationVersionsAreIndependent() throws Exception {
        var f = new Fixture();
        var b = new Fixture();
        String ticket = f.ticket();
        var original = cycle(f.requester, ticket);
        assertThat(f.requester.get(f.tenant + "/sla-policies").statusCode()).isEqualTo(403);
        assertThat(f.owner.get(b.tenant + "/sla-policies").statusCode()).isEqualTo(404);
        assertThat(f.owner.get(f.tenant + "/tickets/" + b.ticket().substring(b.tenant.length() + "/tickets/".length()) + "/sla")
                .statusCode()).isEqualTo(404);
        assertThat(f.owner.get(b.tenant + "/audit-logs").statusCode()).isEqualTo(404);
        assertThat(f.owner.write("POST", f.tenant + "/sla-policies",
                policy(b.calendar, 2, 14, 70), key(), null).statusCode()).isBetween(400, 499);
        data(f.owner.write("POST", f.tenant + "/sla-policies", policy(f.calendar, 2, 14, 70), key(), null), 201);
        assertThat(f.owner.write("POST", f.tenant + "/sla-policies",
                policy(f.calendar, 2, 15, 75), key(), null).statusCode()).isEqualTo(409);
        assertThat(cycle(f.requester, ticket)).isEqualTo(original);
        assertThat(cycle(f.requester, f.ticket()).path("response").path("budgetMinutes").asInt()).isEqualTo(14);
        var fresh = new Client("Legacy configuration fixture");
        assertThat(fresh.get(f.tenant + "/business-calendars").statusCode()).isEqualTo(404);
    }

    @Test
    void missedDeadlinesAreRecoveredOnceAndRiskQueriesAndVersionConflictsAreServerSide() throws Exception {
        var f = new Fixture();
        String ticket = f.ticket();
        byte[] id = binary(ticket.substring(ticket.lastIndexOf('/') + 1));
        clock.advanceSeconds(480);
        var risk = data(f.owner.get(f.tenant + "/tickets?scope=queue&slaRisk=AT_RISK&sort=slaDueAsc"), 200);
        assertThat(risk.size()).isEqualTo(1);
        assertThat(risk.get(0).path("slaRisk").asText()).isEqualTo("AT_RISK");
        assertThat(data(f.owner.get(f.tenant + "/tickets/summary"), 200).path("queueAtRisk").asInt()).isEqualTo(1);
        assertThat(f.requester.get(f.tenant + "/tickets?scope=queue&slaRisk=BREACHED").statusCode()).isEqualTo(403);
        assertThat(data(f.owner.get(f.tenant + "/tickets?scope=queue&slaRisk=BREACHED"), 200).size()).isZero();

        clock.advanceSeconds(3121);
        scheduler.runOnce();
        scheduler.runOnce();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM notification_outbox WHERE ticket_id=? AND event_type IN ('SLA_WARNING','SLA_BREACH')", Integer.class, id))
                .isEqualTo(2);
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM sla_milestones m JOIN ticket_sla_cycles c
                ON c.tenant_id=m.tenant_id AND c.id=m.cycle_id WHERE c.ticket_id=?
                """, Integer.class, id)).isEqualTo(2);
        var overdue = data(f.owner.get(f.tenant + "/tickets?scope=queue&slaRisk=BREACHED"), 200);
        assertThat(overdue.size()).isEqualTo(1);
        assertThat(cycle(f.requester, ticket).path("resolution").path("breachedAt").isTextual()).isTrue();

        f.assign(ticket);
        String tag = etag(f.agent.get(ticket));
        var first = f.agent.write("POST", ticket + "/transitions", Map.of("action", "START"), key(), tag);
        data(first, 200);
        assertThat(f.agent.write("POST", ticket + "/transitions", Map.of("action", "START"), key(), tag).statusCode())
                .isEqualTo(412);
        command(f.agent, ticket, "RESOLVE", "Synthetic late resolution", null, 200);
        assertThat(cycle(f.requester, ticket).path("resolution").path("result").asText()).isEqualTo("BREACHED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM notification_outbox WHERE ticket_id=? AND event_type IN ('SLA_WARNING','SLA_BREACH')", Integer.class, id))
                .isEqualTo(2);
    }

    @Test
    void auditFailureRollsBackSlaWorkflowAndIdempotencyAndExactDeadlineIsMet() throws Exception {
        var f = new Fixture();
        String ticket = f.ticket();
        f.assign(ticket);
        command(f.agent, ticket, "START", null, null, 200);
        String tag = etag(f.agent.get(ticket));
        String commandKey = key();
        var request = Map.of("action", "RESOLVE", "reason", "Synthetic transaction rollback");
        jdbc.execute("ALTER TABLE audit_logs ADD CONSTRAINT phase4_test_stop CHECK (action <> 'TICKET_RESOLVE') NOCHECK");
        try {
            var failed = f.agent.write("POST", ticket + "/transitions", request, commandKey, tag);
            assertThat(failed.statusCode()).isBetween(400, 599);
            var current = f.agent.get(ticket);
            assertThat(etag(current)).isEqualTo(tag);
            assertThat(data(current, 200).path("status").asText()).isEqualTo("IN_PROGRESS");
            assertThat(cycle(f.agent, ticket).path("endedAt").isNull()).isTrue();
            assertThat(f.agent.get(ticket + "/history").body()).doesNotContain("Synthetic transaction rollback");
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM notification_outbox WHERE ticket_id=? AND event_type='TICKET_RESOLVED'",
                    Integer.class, binary(ticket.substring(ticket.lastIndexOf('/') + 1)))).isZero();
        } finally {
            jdbc.execute("ALTER TABLE audit_logs DROP CONSTRAINT phase4_test_stop");
        }
        clock.advanceSeconds(3600);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var scan = executor.submit(scheduler::runOnce);
            var resolve = executor.submit(() -> f.agent.write("POST", ticket + "/transitions", request, commandKey, tag));
            data(resolve.get(15, TimeUnit.SECONDS), 200);
            scan.get(15, TimeUnit.SECONDS);
        }
        assertThat(cycle(f.agent, ticket).path("resolution").path("result").asText()).isEqualTo("MET");
        assertThat(cycle(f.agent, ticket).path("resolution").path("breachedAt").isNull()).isTrue();
        data(f.agent.write("POST", ticket + "/transitions", request, commandKey, tag), 200);
        command(f.requester, ticket, "CLOSE", null, null, 200);
        clock.advanceSeconds(168 * 3600);
        f.requester.login();
        var refused = command(f.requester, ticket, "REOPEN", "Window closed", null, 409);
        assertThat(refused).isNotNull();
    }

    private final class Fixture {
        final Client owner = new Client("Synthetic owner");
        final Client requester = new Client("Synthetic requester");
        final Client agent = new Client("Synthetic agent");
        final String tenant, calendar, category, agentId;

        Fixture() throws Exception {
            tenant = "/tenants/" + data(owner.write("POST", "/tenants",
                    Map.of("name", "Synthetic SLA tenant", "slug", "sla-" + key(), "reportZone", "UTC"),
                    key(), null), 201).path("id").asText();
            join(requester);
            agentId = join(agent);
            data(owner.write("PUT", tenant + "/members/" + agentId + "/roles",
                    Map.of("roleCodes", List.of("AGENT"), "reason", "Synthetic role"), null, null), 200);
            category = data(owner.write("POST", tenant + "/categories",
                    Map.of("code", "LAB", "name", "Synthetic lab"), null, null), 201).path("id").asText();
            var daily = List.of(Map.of("start", "00:00", "end", "24:00"));
            calendar = data(owner.write("POST", tenant + "/business-calendars",
                    Map.of("key", "always", "baseRevision", 0, "zoneId", "UTC", "weeklyIntervals", Map.of(
                        "1", daily, "2", daily, "3", daily, "4", daily, "5", daily, "6", daily, "7", daily),
                        "exceptions", List.of()), key(), null), 201).path("id").asText();
            data(owner.write("POST", tenant + "/sla-policies", policy(calendar, 1, 10, 60), key(), null), 201);
        }

        String join(Client member) throws Exception {
            var invite = data(owner.write("POST", tenant + "/invitations", Map.of("email", member.email),
                    null, null), 201);
            return data(member.write("POST", "/invitations/accept", Map.of("inviteCode", invite.path("inviteCode").asText()),
                    key(), null), 200).path("membership").path("id").asText();
        }

        String ticket() throws Exception {
            var created = requester.write("POST", tenant + "/tickets",
                    Map.of("title", "Synthetic SLA task", "description", "Synthetic description",
                            "categoryId", category, "priority", "P3"), key(), null);
            String path = tenant + "/tickets/" + data(created, 201).path("id").asText();
            command(requester, path, "SUBMIT", null, null, 200);
            return path;
        }

        void assign(String ticket) throws Exception {
            data(owner.write("POST", ticket + "/assignments", Map.of("assigneeMembershipId", agentId),
                    key(), etag(owner.get(ticket))), 200);
        }
    }

    private final class Client {
        final String email = key() + "@example.test";
        final HttpClient http = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();

        Client(String displayName) throws Exception {
            identities.bootstrap(email, PASSWORD, displayName, false);
            login();
        }

        void login() throws Exception {
            data(write("POST", "/auth/login", Map.of("email", email, "password", PASSWORD), null, null), 200);
        }

        HttpResponse<String> get(String path) throws Exception {
            return http.send(request(path).GET().build(), HttpResponse.BodyHandlers.ofString());
        }

        HttpResponse<String> write(String method, String path, Object body, String key, String etag) throws Exception {
            String csrf = data(get("/auth/csrf"), 200).path("token").asText();
            var request = request(path).header("Origin", ORIGIN).header("X-CSRF-TOKEN", csrf)
                    .header("Content-Type", "application/json");
            if (key != null) request.header("Idempotency-Key", key);
            if (etag != null) request.header("If-Match", etag);
            return http.send(request.method(method, HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body))).build(),
                    HttpResponse.BodyHandlers.ofString());
        }

        private HttpRequest.Builder request(String path) {
            return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1" + path))
                    .header("Accept", "application/json, application/problem+json");
        }
    }

    private static JsonNode command(Client actor, String ticket, String action, String reason, String waiting, int status)
            throws Exception {
        var body = new java.util.LinkedHashMap<String, String>(Collections.singletonMap("action", action));
        if (reason != null) body.put("reason", reason);
        if (waiting != null) body.put("waitingReason", waiting);
        return data(actor.write("POST", ticket + "/transitions", body, key(), etag(actor.get(ticket))), status);
    }

    private static JsonNode comment(Client actor, String ticket, String visibility, String body) throws Exception {
        return data(actor.write("POST", ticket + "/comments", Map.of("body", body, "visibility", visibility), key(), null), 201);
    }

    private static JsonNode cycle(Client actor, String ticket) throws Exception {
        return data(actor.get(ticket + "/sla"), 200).get(0);
    }

    private static JsonNode fromCycle(JsonNode list, int cycle) {
        for (var item : list) if (item.path("cycleNo").asInt() == cycle) return item;
        throw new AssertionError("Missing cycle " + cycle);
    }

    private static Map<String, Object> policy(String calendar, int base, int response, int resolution) {
        return Map.of("name", "Synthetic P3", "priority", "P3", "baseRevision", base, "calendarId", calendar,
                "responseMinutes", response, "resolutionMinutes", resolution, "warningPct", 80);
    }

    private static byte[] binary(String id) { return UuidBinaryTypeHandler.bytes(UUID.fromString(id)); }
    private static String etag(HttpResponse<?> response) { return response.headers().firstValue("ETag").orElseThrow(); }
    private static String key() { return UUID.randomUUID().toString(); }

    private static JsonNode data(HttpResponse<String> response, int status) {
        assertThat(response.statusCode()).as("Response body %s", response.body()).isEqualTo(status);
        return JSON.readTree(response.body()).path("data");
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Database {
        @Bean
        DataSource dataSource() {
            var database = new JdbcDataSource();
            database.setURL("jdbc:h2:mem:phase4_test;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE");
            return database;
        }

        @Bean @Primary
        PhaseTwoHttpTest.TestClock phase4Clock() { return new PhaseTwoHttpTest.TestClock(); }
    }
}
