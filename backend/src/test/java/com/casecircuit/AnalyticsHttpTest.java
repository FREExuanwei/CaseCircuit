package com.casecircuit;

import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;

import com.casecircuit.common.infrastructure.UuidBinaryTypeHandler;
import com.casecircuit.identity.application.IdentityService;
import org.h2.jdbcx.JdbcDataSource;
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

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("phase2-test")
@Import(AnalyticsHttpTest.Settings.class)
class AnalyticsHttpTest {
    private static final String RANGE = "from=2026-12-02&to=2026-12-03";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String PASSWORD = "Synthetic analytics phrase 26";
    private static final LocalDateTime FROM = LocalDateTime.parse("2026-12-01T16:00:00");
    private static final LocalDateTime TO = FROM.plusDays(1);

    @LocalServerPort int port;
    @Autowired IdentityService identities;
    @Autowired JdbcTemplate jdbc;

    @Test
    void reportsApplyLocalBoundariesSeparateResponseAndResolutionAndPreserveReopenedCycles() throws Exception {
        var tenant = new Tenant(new Client());
        var first = tenant.ticket(1, "REOPENED", 2, FROM);
        var cancelled = tenant.ticket(2, "CANCELLED", 1, TO.minusMinutes(5));
        tenant.ticket(3, "SUBMITTED", 1, TO);
        tenant.ticket(4, "SUBMITTED", 1, FROM.minusSeconds(1));
        var resolved = tenant.ticket(5, "RESOLVED", 1, FROM.plusHours(2));

        tenant.cycle(first, 1, FROM, "RESOLVED", 120L, 600, 1800);
        tenant.cycle(first, 2, FROM.plusHours(1), null, null, 0, 1800);
        tenant.cycle(cancelled, 1, TO.minusMinutes(5), "CANCELLED", null, 10, 1800);
        tenant.cycle(resolved, 1, FROM.plusHours(2), "RESOLVED", 360L, 1200, 2400);
        tenant.history(first, 2, "RESOLVE", "RESOLVED", FROM.plusSeconds(600));
        tenant.history(first, 3, "CLOSE", "CLOSED", FROM.plusSeconds(660));
        tenant.history(resolved, 2, "RESOLVE", "RESOLVED", FROM.plusHours(2).plusSeconds(1200));

        var summary = data(tenant.owner.get(tenant.path + "/analytics/summary?" + RANGE), 200);
        assertThat(summary.path("reportZone").asText()).isEqualTo("Asia/Shanghai");
        assertThat(summary.path("totalSubmitted").asInt()).isEqualTo(3);
        assertThat(summary.path("cancelled").asInt()).isEqualTo(1);
        assertThat(summary.path("queued").asInt()).isEqualTo(3);
        assertThat(summary.path("resolvedCycles").asInt()).isEqualTo(2);
        assertThat(summary.path("resolutionSamples").asInt()).isEqualTo(2);
        assertThat(summary.path("medianResolutionWorkMinutes").decimalValue()).isEqualByComparingTo("15");
        assertThat(summary.path("averageResponseWorkMinutes").decimalValue()).isEqualByComparingTo("4");
        assertThat(summary.path("responseSla").path("eligible").asInt()).isEqualTo(2);
        assertThat(summary.path("responseSla").path("rate").decimalValue()).isEqualByComparingTo("0.5");
        assertThat(summary.path("resolutionSla").path("eligible").asInt()).isEqualTo(3);
        assertThat(summary.path("resolutionSla").path("met").asInt()).isEqualTo(2);
        assertThat(summary.path("resolutionSla").path("breached").asInt()).isEqualTo(1);

        var trends = data(tenant.owner.get(tenant.path + "/analytics/trends?" + RANGE + "&categoryId=" + tenant.category), 200);
        var day = trends.path("buckets").get(0);
        assertThat(day.path("date").asText()).isEqualTo("2026-12-02");
        assertThat(day.path("submitted").asInt()).isEqualTo(3);
        assertThat(day.path("resolved").asInt()).isEqualTo(2);
        assertThat(day.path("closed").asInt()).isEqualTo(1);
        var workload = data(tenant.owner.get(tenant.path + "/analytics/workload?" + RANGE + "&limit=1"), 200);
        assertThat(workload.get(0).path("resolvedCycles").asInt()).isEqualTo(2);
        assertThat(workload.get(0).path("membershipId").asText()).isEqualTo(tenant.member);
    }

    @Test
    void emptyDataUnauthorisedReportingAndDateRangeLimitsAreExplicit() throws Exception {
        var a = new Tenant(new Client());
        var b = new Tenant(new Client());
        var aSummary = a.path + "/analytics/summary?" + RANGE;
        var empty = data(a.owner.get(aSummary), 200);
        assertThat(empty.path("totalSubmitted").asInt()).isZero();
        assertThat(empty.path("responseSla").path("rate").isNull()).isTrue();
        assertThat(empty.path("resolutionSla").path("rate").isNull()).isTrue();
        assertThat(empty.path("medianResolutionWorkMinutes").isNull()).isTrue();
        assertThat(a.owner.get(b.path + "/analytics/summary?" + RANGE).statusCode()).isEqualTo(404);
        assertThat(a.owner.get(aSummary + "&categoryId=" + b.category).statusCode()).isEqualTo(404);
        assertThat(a.owner.get(a.path + "/analytics/summary?from=2026-01-01&to=2026-05-01").statusCode()).isEqualTo(400);
        var requester = new Client();
        var invite = data(a.owner.post(a.path + "/invitations", Map.of("email", requester.email)), 201);
        data(requester.post("/invitations/accept", Map.of("inviteCode", invite.path("inviteCode").asText())), 200);
        assertThat(requester.get(a.path + "/analytics/trends?" + RANGE).statusCode()).isEqualTo(403);
        assertThat(requester.get(a.path + "/analytics/workload?" + RANGE).statusCode()).isEqualTo(403);
    }

    private final class Tenant {
        final Client owner;
        final String path, member, category;
        final byte[] tenantId, policy;

        Tenant(Client owner) throws Exception {
            this.owner = owner;
            String id = data(owner.post("/tenants", Map.of("name", "Synthetic metrics", "slug", "metrics-" + UUID.randomUUID(),
                    "reportZone", "Asia/Shanghai")), 201).path("id").asText();
            path = "/tenants/" + id;
            tenantId = bytes(id);
            member = data(owner.get(path + "/me"), 200).path("membershipId").asText();
            category = data(owner.post(path + "/categories", Map.of("code", "METRICS", "name", "Synthetic reporting")), 201)
                    .path("id").asText();
            policy = jdbc.queryForObject("SELECT id FROM sla_policies WHERE tenant_id=? AND priority='P3'", byte[].class, tenantId);
        }

        byte[] ticket(long number, String status, int cycles, LocalDateTime opened) {
            byte[] id = UuidBinaryTypeHandler.bytes(UUID.randomUUID());
            jdbc.update("""
                    INSERT INTO tickets(id,tenant_id,number,requester_member_id,category_id,title,description,priority,
                        status,version,cycle_no,created_at,updated_at,first_submitted_at)
                    VALUES (?,?,?,?,?,'Synthetic metric example','Synthetic test body','P3',?,5,?,?,?,?)
                    """, id, tenantId, number, bytes(member), bytes(category), status, cycles, opened, opened, opened);
            return id;
        }

        void cycle(byte[] ticket, int no, LocalDateTime opened, String kind, Long responseSeconds,
                long resolutionSeconds, long budget) {
            var ended = kind == null ? null : opened.plusSeconds(resolutionSeconds);
            jdbc.update("""
                    INSERT INTO ticket_sla_cycles(id,tenant_id,ticket_id,policy_id,cycle_no,opened_at,ended_at,
                        end_kind,response_due_at,responded_at,response_work_seconds,resolution_due_at,
                        resolution_work_seconds,last_resumed_at,resolved_by)
                    VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                    """, UuidBinaryTypeHandler.bytes(UUID.randomUUID()), tenantId, ticket, policy, no, opened, ended, kind,
                    no == 1 ? opened.plusSeconds(300) : null, responseSeconds == null ? null : opened.plusSeconds(responseSeconds),
                    responseSeconds, opened.plusSeconds(budget), resolutionSeconds, opened,
                    "RESOLVED".equals(kind) ? bytes(member) : null);
        }

        void history(byte[] ticket, long version, String command, String state, LocalDateTime at) {
            jdbc.update("""
                    INSERT INTO ticket_status_histories(id,tenant_id,ticket_id,actor_member_id,command,from_state,
                        to_state,ticket_version,cycle_no,reason_visibility,occurred_at)
                    VALUES (?,?,?,?,?,'IN_PROGRESS',?,?,1,'PUBLIC',?)
                    """, UuidBinaryTypeHandler.bytes(UUID.randomUUID()), tenantId, ticket, bytes(member), command, state, version, at);
        }
    }

    private final class Client {
        final String email = UUID.randomUUID() + "@example.test";
        final HttpClient http = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();

        Client() throws Exception {
            identities.bootstrap(email, PASSWORD, "Synthetic analytics user", false);
            data(post("/auth/login", Map.of("email", email, "password", PASSWORD)), 200);
        }

        HttpResponse<String> get(String path) throws Exception { return send(request(path).GET()); }

        HttpResponse<String> post(String path, Object body) throws Exception {
            var token = data(get("/auth/csrf"), 200).path("token").asText();
            return send(request(path).header("Origin", "http://127.0.0.1:5173").header("X-CSRF-TOKEN", token)
                    .header("Idempotency-Key", UUID.randomUUID().toString()).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body))));
        }

        private HttpRequest.Builder request(String path) {
            return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1" + path))
                    .header("Accept", "application/json, application/problem+json");
        }

        private HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
            return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    private static byte[] bytes(String id) { return UuidBinaryTypeHandler.bytes(UUID.fromString(id)); }

    private static JsonNode data(HttpResponse<String> response, int status) {
        assertThat(response.statusCode()).as("Response %s", response.body()).isEqualTo(status);
        return JSON.readTree(response.body()).path("data");
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Settings {
        @Bean
        DataSource database() {
            var database = new JdbcDataSource();
            database.setURL("jdbc:h2:mem:phase5_analytics;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE");
            return database;
        }

        @Bean @Primary
        Clock reportClock() { return Clock.fixed(TO.toInstant(ZoneOffset.UTC), ZoneOffset.UTC); }
    }
}
