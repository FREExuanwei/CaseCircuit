package com.casecircuit;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

import com.casecircuit.common.infrastructure.UuidBinaryTypeHandler;
import com.casecircuit.identity.application.IdentityService;
import com.casecircuit.notification.application.NotificationDelivery;
import com.casecircuit.notification.web.NotificationStreams;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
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
        properties = {"casecircuit.notification.stream.pulse=60s"})
@ActiveProfiles("phase2-test")
@Import(PhaseFiveNotificationTest.Database.class)
class PhaseFiveNotificationTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String PASSWORD = "Synthetic notification testing 2605";
    private static final String ORIGIN = "http://127.0.0.1:5173";

    @LocalServerPort int port;
    @Autowired IdentityService identities;
    @Autowired PhaseTwoHttpTest.TestClock clock;
    @Autowired NotificationDelivery delivery;
    @Autowired NotificationStreams streams;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach void rateLimitWindow() { clock.advanceSeconds(61); }

    @Test
    void concurrentlyDeliversOnceAndRechecksAssignmentAndInternalVisibility() throws Exception {
        var f = new Fixture();
        var second = f.agent("Synthetic replacement");
        var ticket = f.submit();
        f.assign(ticket, f.agent, null);
        assertThat(f.count(f.agent.client)).isZero();

        var barrier = new CyclicBarrier(2);
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = workers.submit(() -> { barrier.await(); return delivery.runOnce(); });
            var next = workers.submit(() -> { barrier.await(); return delivery.runOnce(); });
            first.get(15, TimeUnit.SECONDS);
            next.get(15, TimeUnit.SECONDS);
        }
        assertThat(f.count(f.agent.client)).isEqualTo(1);
        var assigned = data(f.agent.client.get(f.inbox + "?unread=true&type=TICKET_ASSIGNED"), 200).get(0);
        String notice = f.inbox + "/" + assigned.path("id").asText() + "/read";
        assertThat(f.requester.client.write("PUT", notice, null, null, null).statusCode()).isEqualTo(404);
        var read = data(f.agent.client.write("PUT", notice, null, null, null), 200);
        assertThat(read.path("readAt").isTextual()).isTrue();
        assertThat(data(f.agent.client.write("PUT", notice, null, null, null), 200)).isEqualTo(read);
        assertThat(data(f.agent.client.get(f.inbox + "?unread=false"), 200)).hasSize(1);

        data(f.owner.write("POST", ticket + "/comments", Map.of("visibility", "INTERNAL", "body", "Synthetic private note"), key(), null), 201);
        delivery.runOnce();
        assertThat(data(f.agent.client.get(f.inbox + "?type=INTERNAL_COMMENT"), 200)).hasSize(1);
        assertThat(data(f.requester.client.get(f.inbox + "?type=INTERNAL_COMMENT"), 200)).isEmpty();
        assertThat(f.agent.client.get(f.inbox).body()).doesNotContain("Synthetic private note");
        f.assign(ticket, second, "Synthetic transfer");
        delivery.runOnce();
        assertThat(data(f.agent.client.get(f.inbox), 200)).isEmpty();
        assertThat(f.agent.client.write("PUT", notice, null, null, null).statusCode()).isEqualTo(404);
        assertThat(f.count(second.client)).isEqualTo(1);
        assertThat(data(f.requester.client.write("PUT", f.inbox + "/read-all", null, null, null), 200)
                .path("updatedCount").asInt()).isEqualTo(2);
        assertThat(f.count(f.requester.client)).isZero();
        assertThat(new Client().get(f.inbox).statusCode()).isEqualTo(401);
        assertThat(f.owner.get(f.inbox.replace(f.tenantId, key())).statusCode()).isEqualTo(404);
    }

    @Test
    void partialFailureRollsBackBothRecipientsAndRetryBackoffStopsAtTheLimit() throws Exception {
        var f = new Fixture();
        var ticket = f.submit();
        f.assign(ticket, f.agent, null);
        var ticketId = ticket.substring(ticket.lastIndexOf('/') + 1);
        String rejected = (f.agent.id.compareTo(f.requester.id) > 0 ? f.agent.id : f.requester.id).replace("-", "");
        jdbc.execute("ALTER TABLE notifications ADD CONSTRAINT test_notification_failure CHECK "
                + "(type <> 'TICKET_ASSIGNED' OR recipient_member_id <> X'" + rejected + "') NOCHECK");
        try {
            delivery.runOnce();
            assertThat(f.count(f.requester.client)).isZero();
            assertThat(f.count(f.agent.client)).isZero();
            assertThat(attempts(ticketId)).isEqualTo(1);
            delivery.runOnce();
            assertThat(attempts(ticketId)).isEqualTo(1);
            for (int attempt = 2; attempt <= 8; attempt++) {
                clock.advanceSeconds(300);
                delivery.runOnce();
                assertThat(attempts(ticketId)).isEqualTo(attempt);
            }
        } finally {
            jdbc.execute("ALTER TABLE notifications DROP CONSTRAINT test_notification_failure");
        }
        clock.advanceSeconds(300);
        delivery.runOnce();
        assertThat(jdbc.queryForObject("SELECT status FROM notification_outbox WHERE ticket_id=? AND event_type='TICKET_ASSIGNED'",
                String.class, binary(ticketId))).isEqualTo("FAILED");
        assertThat(f.count(f.agent.client)).isZero();
        assertThat(data(f.agent.client.get(ticket), 200).path("status").asText()).isEqualTo("ASSIGNED");

        // A second event succeeds after one transient failure, without affecting the failed event.
        var nextTicket = f.submit();
        f.assign(nextTicket, f.agent, null);
        jdbc.execute("ALTER TABLE notifications ADD CONSTRAINT test_notification_failure CHECK (type <> 'TICKET_ASSIGNED') NOCHECK");
        try { delivery.runOnce(); }
        finally { jdbc.execute("ALTER TABLE notifications DROP CONSTRAINT test_notification_failure"); }
        clock.advanceSeconds(5);
        delivery.runOnce();
        assertThat(f.count(f.agent.client)).isEqualTo(1);
    }

    @Test
    @Timeout(15)
    void liveHintsContainNoTicketIdentifiersAndRevokedMembershipClosesTheStream() throws Exception {
        var f = new Fixture();
        var stream = f.inbox + "/stream";
        var anonymous = new Client().stream(stream);
        try (var rejected = anonymous.body()) { assertThat(anonymous.statusCode()).isEqualTo(401); }
        var response = f.agent.client.stream(stream);
        assertThat(response.statusCode()).isEqualTo(200);
        try (var body = new BufferedReader(new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
            assertThat(event(body)).contains("event:ready");
            var ticket = f.submit();
            f.assign(ticket, f.agent, null);
            delivery.runOnce();
            streams.pulse();
            assertThat(event(body)).contains("event:notifications-changed", "data:{}")
                    .doesNotContain(ticket.substring(ticket.lastIndexOf('/') + 1));
            assertThat(f.count(f.agent.client)).isEqualTo(1);
            var replacement = f.agent("Synthetic stream replacement");
            f.assign(ticket, replacement, "Synthetic transfer");
            data(f.owner.write("PATCH", "/tenants/" + f.tenantId + "/members/" + f.agent.id,
                    Map.of("status", "DISABLED", "reason", "Synthetic revocation"), null, null), 200);
            streams.pulse();
            assertThat(body.readLine()).isNull();
        }
        assertThat(f.agent.client.get(f.inbox).statusCode()).isEqualTo(404);

        var requesterStream = f.requester.client.stream(stream);
        assertThat(requesterStream.statusCode()).isEqualTo(200);
        try (var body = new BufferedReader(new InputStreamReader(requesterStream.body(), StandardCharsets.UTF_8))) {
            assertThat(event(body)).contains("event:ready");
            assertThat(f.count(f.requester.client)).isEqualTo(1);
            assertThat(f.requester.client.write("POST", "/auth/logout", null, null, null).statusCode()).isEqualTo(204);
            streams.pulse();
            assertThat(body.readLine()).isNull();
        }
        assertThat(f.requester.client.get(f.inbox).statusCode()).isEqualTo(401);
    }

    private int attempts(String id) {
        return jdbc.queryForObject("SELECT attempt_count FROM notification_outbox WHERE ticket_id=? AND event_type='TICKET_ASSIGNED'",
                Integer.class, binary(id));
    }

    private final class Fixture {
        final Client owner = new Client("Synthetic owner");
        final String tenantId;
        final String inbox;
        final String tickets;
        final String category;
        final Member requester;
        final Member agent;

        Fixture() throws Exception {
            tenantId = data(owner.write("POST", "/tenants", Map.of("name", "Synthetic notifications", "slug", "notify-" + key(),
                    "reportZone", "UTC"), key(), null), 201).path("id").asText();
            inbox = "/tenants/" + tenantId + "/notifications";
            tickets = "/tenants/" + tenantId + "/tickets";
            category = data(owner.write("POST", "/tenants/" + tenantId + "/categories", Map.of("code", "LAB",
                    "name", "Synthetic lab"), null, null), 201).path("id").asText();
            requester = join("Synthetic requester");
            agent = agent("Synthetic agent");
        }

        Member join(String name) throws Exception {
            var client = new Client(name);
            var invite = data(owner.write("POST", "/tenants/" + tenantId + "/invitations", Map.of("email", client.email),
                    null, null), 201);
            var membership = data(client.write("POST", "/invitations/accept", Map.of("inviteCode", invite.path("inviteCode").asText()),
                    key(), null), 200).path("membership");
            return new Member(client, membership.path("id").asText());
        }

        Member agent(String name) throws Exception {
            var member = join(name);
            data(owner.write("PUT", "/tenants/" + tenantId + "/members/" + member.id + "/roles",
                    Map.of("roleCodes", Set.of("AGENT"), "reason", "Synthetic grants"), null, null), 200);
            return member;
        }

        String submit() throws Exception {
            var draft = requester.client.write("POST", tickets, Map.of("title", "Synthetic ticket", "description", "Synthetic details",
                    "categoryId", category), key(), null);
            var path = tickets + "/" + data(draft, 201).path("id").asText();
            data(requester.client.write("POST", path + "/transitions", Map.of("action", "SUBMIT"), key(), tag(draft)), 200);
            return path;
        }

        void assign(String ticket, Member candidate, String reason) throws Exception {
            data(owner.write("POST", ticket + "/assignments", reason == null ? Map.of("assigneeMembershipId", candidate.id)
                    : Map.of("assigneeMembershipId", candidate.id, "reason", reason), key(), tag(owner.get(ticket))), 200);
        }

        long count(Client client) throws Exception { return data(client.get(inbox + "/unread-count"), 200).path("count").asLong(); }
    }

    private record Member(Client client, String id) { }

    private final class Client {
        final HttpClient http = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
        final String email = key() + "@example.test";

        Client() { }
        Client(String name) throws Exception {
            identities.bootstrap(email, PASSWORD, name, false);
            data(write("POST", "/auth/login", Map.of("email", email, "password", PASSWORD), null, null), 200);
        }

        HttpResponse<String> get(String path) throws Exception {
            return http.send(request(path).header("Accept", "application/json, application/problem+json").GET().build(),
                    HttpResponse.BodyHandlers.ofString());
        }

        HttpResponse<InputStream> stream(String path) throws Exception {
            return http.send(request(path).header("Accept", "text/event-stream, application/problem+json").GET().build(),
                    HttpResponse.BodyHandlers.ofInputStream());
        }

        HttpResponse<String> write(String method, String path, Object body, String key, String tag) throws Exception {
            String csrf = data(get("/auth/csrf"), 200).path("token").asText();
            var builder = request(path).header("Origin", ORIGIN).header("X-CSRF-TOKEN", csrf)
                    .header("Accept", "application/json, application/problem+json");
            if (key != null) builder.header("Idempotency-Key", key);
            if (tag != null) builder.header("If-Match", tag);
            if (body != null) builder.header("Content-Type", "application/json");
            var payload = body == null ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body));
            return http.send(builder.method(method, payload).build(), HttpResponse.BodyHandlers.ofString());
        }

        private HttpRequest.Builder request(String path) {
            return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1" + path));
        }
    }

    private static String event(BufferedReader body) throws Exception {
        var result = new StringBuilder();
        for (String line; (line = body.readLine()) != null && !line.isEmpty();) result.append(line).append('\n');
        return result.toString();
    }

    private static JsonNode data(HttpResponse<String> response, int status) {
        assertThat(response.statusCode()).as("Response: %s", response.body()).isEqualTo(status);
        return JSON.readTree(response.body()).path("data");
    }

    private static String tag(HttpResponse<?> response) { return response.headers().firstValue("ETag").orElseThrow(); }
    private static String key() { return UUID.randomUUID().toString(); }
    private static byte[] binary(String id) { return UuidBinaryTypeHandler.bytes(UUID.fromString(id)); }

    @TestConfiguration(proxyBeanMethods = false)
    static class Database {
        @Bean DataSource dataSource() {
            var database = new JdbcDataSource();
            database.setURL("jdbc:h2:mem:phase5_notifications;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE");
            return database;
        }
        @Bean @Primary PhaseTwoHttpTest.TestClock notificationClock() { return new PhaseTwoHttpTest.TestClock(); }
    }
}
