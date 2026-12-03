package com.casecircuit;

import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.casecircuit.common.infrastructure.UuidBinaryTypeHandler;
import com.casecircuit.identity.application.IdentityService;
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
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import javax.sql.DataSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"casecircuit.registration-enabled=true", "spring.liquibase.enabled=true"})
@ActiveProfiles("phase2-test")
@Import(PhaseThreeHttpTest.TicketTestDatabase.class)
class PhaseThreeHttpTest {
    private static final String ORIGIN = "http://127.0.0.1:5173";
    private static final String PASSWORD = "Synthetic ticket fixture 2601";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired IdentityService identities;
    @Autowired PhaseTwoHttpTest.TestClock clock;

    @BeforeEach
    void freshRateLimitWindow() {
        clock.advanceSeconds(61);
    }

    @Test
    void draftSubmissionAndQueueSearchValidateDataAndUseSignedServerPagination() throws Exception {
        var f = new Fixture();
        var created = f.requester.write("POST", f.tickets(), Map.of(), key(), null);
        var ticket = data(created, 201);
        String path = f.tickets() + "/" + ticket.path("id").asText();
        assertThat(ticket.path("status").asText()).isEqualTo("DRAFT");
        assertThat(ticket.path("number").isNull()).isTrue();
        assertThat(f.owner.get(path).statusCode()).isEqualTo(404);
        assertThat(new Client().get(path).statusCode()).isEqualTo(401);

        String etag = etag(created);
        assertThat(f.requester.write("PATCH", path + "/draft", Map.of("status", "CLOSED"), null, etag).statusCode()).isEqualTo(400);
        assertThat(f.requester.write("PATCH", path + "/draft", Map.of("title", "x".repeat(121)), null, etag).statusCode()).isEqualTo(400);
        assertThat(f.requester.write("PATCH", path + "/draft", Map.of("priority", "P9"), null, etag).statusCode()).isEqualTo(400);
        assertThat(command(f.requester, path, "SUBMIT", null, etag, key()).statusCode()).isBetween(400, 499);
        var edited = f.requester.write("PATCH", path + "/draft",
                draft("Access check", f.category, "P1"), null, etag);
        data(edited, 200);
        assertThat(command(f.requester, path, "SUBMIT", null, null, key()).statusCode()).isEqualTo(428);
        var submitted = command(f.requester, path, "SUBMIT", null, etag(edited), key());
        assertThat(data(submitted, 200).path("number").asText()).matches("CC-\\d{6,}");
        assertThat(f.requester.write("PATCH", path + "/draft", Map.of("title", "late"), null, etag(submitted)).statusCode()).isEqualTo(409);
        createSubmitted(f.owner, f.tickets(), f.category, "Another incident", "P3");

        String query = f.tickets() + "?scope=queue&limit=1&sort=createdAsc";
        var firstResponse = f.owner.get(query);
        var first = data(firstResponse, 200);
        String cursor = JSON.readTree(firstResponse.body()).path("meta").path("nextCursor").asText();
        assertThat(first).hasSize(1);
        assertThat(cursor).isNotBlank().isNotEqualTo("null");
        var second = data(f.owner.get(query + "&cursor=" + cursor), 200);
        assertThat(second).hasSize(1);
        assertThat(second.get(0).path("id").asText()).isNotEqualTo(first.get(0).path("id").asText());
        assertThat(f.owner.get(query + "&priority=P1&cursor=" + cursor).statusCode()).isEqualTo(400);
        assertThat(f.owner.get(f.tickets() + "?scope=queue&sort=unknown").statusCode()).isEqualTo(400);
        assertThat(f.requester.get(f.tickets() + "?scope=queue").statusCode()).isEqualTo(403);
        assertThat(data(f.owner.get(f.tickets() + "?scope=queue&q=Access&priority=P1&status=SUBMITTED&categoryId="
                + f.category + "&createdFrom=2026-11-29T00:00:00Z&createdTo=2026-12-02T00:00:00Z"), 200))
                .hasSize(1);
    }

    @Test
    void assignmentTransferAndResolutionKeepPermissionsAndHistoryConsistent() throws Exception {
        var f = new Fixture();
        var first = f.agent("First agent");
        var replacement = f.agent("Replacement agent");
        String path = createSubmitted(f.requester, f.tickets(), f.category, "Handle account request", "P2");
        String initial = etag(f.requester.get(path));
        assertThat(f.requester.write("POST", path + "/assignments", Map.of("assigneeMembershipId", first.member), key(), initial)
                .statusCode()).isEqualTo(403);
        assertThat(command(f.requester, path, "RESOLVE", "No direct transition", initial, key()).statusCode()).isBetween(400, 499);
        var assigned = assign(f.owner, path, first.member, null, initial, key());
        data(assigned, 200);
        assertThat(f.owner.write("PATCH", f.tenant + "/members/" + first.member,
                Map.of("status", "DISABLED", "reason", "Active test assignment"), null, null).statusCode()).isEqualTo(409);
        assertThat(f.owner.write("PUT", f.tenant + "/members/" + first.member + "/roles",
                Map.of("roleCodes", Set.of(), "reason", "Active test assignment"), null, null).statusCode()).isEqualTo(409);
        assertThat(first.client.write("POST", f.tenant + "/me/leave", null, null, null).statusCode()).isEqualTo(409);
        var operator = new Client("Synthetic platform maintainer", true);
        assertThat(operator.write("PATCH", "/platform/users/" + first.client.userId,
                Map.of("status", "DISABLED", "reason", "Active test assignment"), null, null).statusCode()).isEqualTo(409);

        var started = command(first.client, path, "START", null, etag(first.client.get(path)), key());
        assertThat(data(started, 200).path("status").asText()).isEqualTo("IN_PROGRESS");
        assertThat(assign(f.owner, path, replacement.member, null, etag(started), key()).statusCode()).isBetween(400, 499);
        data(assign(f.owner, path, replacement.member, "Synthetic internal transfer reason", etag(started), key()), 200);
        assertThat(first.client.get(path).statusCode()).isEqualTo(404);
        assertThat(data(replacement.client.get(path), 200).path("status").asText()).isEqualTo("IN_PROGRESS");
        assertThat(data(f.owner.get(path + "/assignments"), 200)).hasSize(2);
        assertThat(f.requester.get(path + "/assignments").body()).doesNotContain("Synthetic internal transfer reason");
        assertThat(f.requester.get(path + "/history").body()).doesNotContain("Synthetic internal transfer reason");

        var cleared = f.owner.write("PUT", f.tenant + "/members/" + first.member + "/roles",
                Map.of("roleCodes", Set.of(), "reason", "Transferred"), null, null);
        data(cleared, 200);
        var resolved = command(replacement.client, path, "RESOLVE", "Account access restored",
                etag(replacement.client.get(path)), key());
        assertThat(data(resolved, 200).path("status").asText()).isEqualTo("RESOLVED");
        var closed = command(f.requester, path, "CLOSE", null, etag(resolved), key());
        assertThat(data(closed, 200).path("status").asText()).isEqualTo("CLOSED");
        assertThat(f.requester.get(path + "/history").body()).contains("Account access restored");
        assertThat(command(f.requester, path, "SUBMIT", null, etag(closed), key()).statusCode()).isEqualTo(409);
    }

    @Test
    void categoryDeactivationAndTriageDoNotChangeSubmittedDescriptionOrExposePrivateReasons() throws Exception {
        var f = new Fixture();
        String path = createSubmitted(f.requester, f.tickets(), f.category, "Triage account request", "P3");
        var newCategory = data(f.owner.write("POST", f.tenant + "/categories",
                Map.of("code", "PLATFORM", "name", "Other platform support"), null, null), 201).path("id").asText();
        var triaged = f.owner.write("PATCH", path + "/triage",
                Map.of("priority", "P1", "categoryId", newCategory, "reason", "Synthetic private triage reason"),
                null, etag(f.owner.get(path)));
        var detail = data(triaged, 200);
        assertThat(detail.path("priority").asText()).isEqualTo("P1");
        assertThat(detail.path("categoryId").asText()).isEqualTo(newCategory);
        assertThat(detail.path("description").asText()).isEqualTo("Synthetic description for verification");
        assertThat(f.owner.get(path + "/history").body()).contains("Synthetic private triage reason");
        assertThat(f.requester.get(path + "/history").body()).doesNotContain("Synthetic private triage reason");
        assertThat(data(f.owner.get(f.tickets() + "/summary"), 200).path("queueOpen").asInt()).isEqualTo(1);
        assertThat(data(f.requester.get(f.tickets() + "/summary"), 200).path("mineSubmitted").asInt()).isEqualTo(1);

        var draftResponse = f.requester.write("POST", f.tickets(), draft("Invalidated draft", newCategory, "P3"), key(), null);
        String draftPath = f.tickets() + "/" + data(draftResponse, 201).path("id").asText();
        data(f.owner.write("PATCH", f.tenant + "/categories/" + newCategory, Map.of("active", false), null, null), 200);
        assertThat(f.requester.get(f.tenant + "/categories").body()).doesNotContain(newCategory);
        assertThat(f.owner.get(f.tenant + "/categories?includeInactive=true").body()).contains(newCategory);
        assertThat(command(f.requester, draftPath, "SUBMIT", null, etag(draftResponse), key()).statusCode()).isBetween(400, 499);
        var cleared = f.requester.write("PATCH", draftPath + "/draft", Collections.singletonMap("categoryId", null),
                null, etag(draftResponse));
        assertThat(data(cleared, 200).path("categoryId").isNull()).isTrue();
        assertThat(data(f.requester.get(path + "/actions"), 200).path("categoryName").asText())
                .isEqualTo("Other platform support");
    }

    @Test
    void privateNotesAndCrossTenantAssociationsAreEnforcedAtApiAndDatabase() throws Exception {
        var a = new Fixture();
        var b = new Fixture();
        var agentA = a.agent("Local agent");
        var agentB = b.agent("Other tenant agent");
        String ticket = createSubmitted(a.requester, a.tickets(), a.category, "Ticket belongs to A", "P3");
        String foreign = createSubmitted(b.requester, b.tickets(), b.category, "Ticket belongs to B", "P3");
        assertThat(data(a.requester.get(ticket), 200).path("number").asText())
                .isEqualTo(data(b.requester.get(foreign), 200).path("number").asText());
        String foreignId = foreign.substring(foreign.lastIndexOf('/') + 1);
        var cross = a.tickets() + "/" + foreignId;
        assertThat(a.owner.get(cross).statusCode()).isEqualTo(404);
        assertThat(a.owner.get(cross + "/comments").statusCode()).isEqualTo(404);
        assertThat(a.owner.write("PATCH", cross + "/draft", Map.of("title", "Different"), null, etag(a.owner.get(ticket)))
                .statusCode()).isEqualTo(404);
        assertThat(assign(a.owner, ticket, agentB.member, null, etag(a.owner.get(ticket)), key()).statusCode())
                .isBetween(400, 499);
        assertThat(a.requester.write("POST", a.tickets(), draft("Bad category", b.category, "P3"), key(), null)
                .statusCode()).isBetween(400, 499);
        assertThatThrownBy(() -> jdbc.update("UPDATE tickets SET category_id=? WHERE id=?",
                binary(b.category), binary(ticket.substring(ticket.lastIndexOf('/') + 1))))
                .isInstanceOf(DataIntegrityViolationException.class);

        data(assign(a.owner, ticket, agentA.member, null, etag(a.owner.get(ticket)), key()), 200);
        String commentKey = key();
        Map<String, String> reply = Map.of("visibility", "PUBLIC", "body", "<b>Literal plain text</b>");
        var comment = data(agentA.client.write("POST", ticket + "/comments", reply, commentKey, null), 201);
        assertThat(data(agentA.client.write("POST", ticket + "/comments", reply, commentKey, null), 201)).isEqualTo(comment);
        data(agentA.client.write("POST", ticket + "/comments",
                Map.of("visibility", "INTERNAL", "body", "Internal fixture note"), key(), null), 201);
        assertThat(a.requester.write("POST", ticket + "/comments",
                Map.of("visibility", "INTERNAL", "body", "Denied fixture note"), key(), null).statusCode()).isEqualTo(403);
        var requesterComments = data(a.requester.get(ticket + "/comments?limit=1"), 200);
        assertThat(requesterComments).hasSize(1);
        assertThat(requesterComments.get(0).path("body").asText()).isEqualTo(reply.get("body"));
        assertThat(data(a.owner.get(ticket + "/comments"), 200)).hasSize(2);
        var disabled = a.join("Disabled member");
        data(a.owner.write("PATCH", a.tenant + "/members/" + disabled.member,
                Map.of("status", "DISABLED", "reason", "Synthetic denial"), null, null), 200);
        assertThat(disabled.client.get(a.tickets()).statusCode()).isEqualTo(404);
    }

    @Test
    void concurrentSubmissionsAllocateDistinctNumbersAndStaleAssignmentLoses() throws Exception {
        var f = new Fixture();
        var one = f.agent("First worker");
        var two = f.agent("Second worker");
        var secondDispatcher = f.join("Second dispatcher");
        f.give(secondDispatcher.member, "DISPATCHER");
        var a = f.requester.write("POST", f.tickets(), draft("First concurrent", f.category, "P3"), key(), null);
        var b = f.owner.write("POST", f.tickets(), draft("Second concurrent", f.category, "P3"), key(), null);
        String firstPath = f.tickets() + "/" + data(a, 201).path("id").asText();
        String secondPath = f.tickets() + "/" + data(b, 201).path("id").asText();
        var submitGate = new CyclicBarrier(2);
        try (var clientTasks = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = clientTasks.submit(() -> {
                submitGate.await(5, TimeUnit.SECONDS);
                return command(f.requester, firstPath, "SUBMIT", null, etag(a), key());
            });
            var second = clientTasks.submit(() -> {
                submitGate.await(5, TimeUnit.SECONDS);
                return command(f.owner, secondPath, "SUBMIT", null, etag(b), key());
            });
            assertThat(data(first.get(15, TimeUnit.SECONDS), 200).path("number").asText())
                    .isNotEqualTo(data(second.get(15, TimeUnit.SECONDS), 200).path("number").asText());

            String commonTag = etag(f.owner.get(firstPath));
            String firstKey = key();
            var assignGate = new CyclicBarrier(2);
            var left = clientTasks.submit(() -> {
                assignGate.await(5, TimeUnit.SECONDS);
                return assign(f.owner, firstPath, one.member, null, commonTag, firstKey);
            });
            var right = clientTasks.submit(() -> {
                assignGate.await(5, TimeUnit.SECONDS);
                return assign(secondDispatcher.client, firstPath, two.member, null, commonTag, key());
            });
            HttpResponse<String> leftResult = left.get(15, TimeUnit.SECONDS);
            HttpResponse<String> rightResult = right.get(15, TimeUnit.SECONDS);
            assertThat(List.of(leftResult.statusCode(), rightResult.statusCode())).containsExactlyInAnyOrder(200, 412);
            assertThat(data(f.owner.get(firstPath + "/assignments"), 200)).hasSize(1);
            if (leftResult.statusCode() == 200) {
                assertThat(data(assign(f.owner, firstPath, one.member, null, commonTag, firstKey), 200))
                        .isEqualTo(data(leftResult, 200));
                assertThat(assign(f.owner, firstPath, two.member, null, commonTag, firstKey).statusCode()).isEqualTo(409);
            }
        }
    }

    @Test
    void historyWriteFailureRollsBackVersionCounterAndReceipt() throws Exception {
        var f = new Fixture();
        var draftResponse = f.requester.write("POST", f.tickets(), draft("Rollback test", f.category, "P3"), key(), null);
        String path = f.tickets() + "/" + data(draftResponse, 201).path("id").asText();
        String commandKey = key();
        jdbc.execute("ALTER TABLE ticket_status_histories ADD CONSTRAINT phase3_test_block_submit CHECK (command <> 'SUBMIT') NOCHECK");
        try {
            assertThat(command(f.requester, path, "SUBMIT", null, etag(draftResponse), commandKey).statusCode())
                    .isBetween(400, 599);
            var unchanged = f.requester.get(path);
            assertThat(etag(unchanged)).isEqualTo(etag(draftResponse));
            assertThat(data(unchanged, 200).path("number").isNull()).isTrue();
            assertThat(data(f.requester.get(path + "/history"), 200)).isEmpty();
        } finally {
            jdbc.execute("ALTER TABLE ticket_status_histories DROP CONSTRAINT phase3_test_block_submit");
        }
        var retried = command(f.requester, path, "SUBMIT", null, etag(draftResponse), commandKey);
        assertThat(data(retried, 200).path("number").asText()).isEqualTo("CC-000001");
        assertThat(data(f.requester.get(path + "/history"), 200)).hasSize(1);
    }

    private record Member(Client client, String member) {}

    private final class Fixture {
        final Client owner = new Client("Ticket owner");
        final Client requester;
        final String tenant;
        final String category;

        Fixture() throws Exception {
            tenant = "/tenants/" + data(owner.write("POST", "/tenants",
                    Map.of("name", "Ticket test tenant", "slug", "case-" + key(), "reportZone", "UTC"), key(), null),
                    201).path("id").asText();
            category = data(owner.write("POST", tenant + "/categories",
                    Map.of("code", "ACCESS", "name", "Account access"), null, null), 201).path("id").asText();
            requester = join("Ticket requester").client;
        }

        Member join(String name) throws Exception {
            var client = new Client(name);
            var invite = data(owner.write("POST", tenant + "/invitations", Map.of("email", client.email), null, null), 201);
            var joined = data(client.write("POST", "/invitations/accept",
                    Map.of("inviteCode", invite.path("inviteCode").asText()), key(), null), 200);
            return new Member(client, joined.path("membership").path("id").asText());
        }

        void give(String member, String role) throws Exception {
            data(owner.write("PUT", tenant + "/members/" + member + "/roles",
                    Map.of("roleCodes", Set.of(role), "reason", "Ticket role fixture"), null, null), 200);
        }

        Member agent(String name) throws Exception {
            Member agent = join(name);
            give(agent.member, "AGENT");
            return agent;
        }

        String tickets() { return tenant + "/tickets"; }
    }

    private final class Client {
        final HttpClient client = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
        final String email = key() + "@example.test";
        String userId;

        Client() {}
        Client(String name) throws Exception { this(name, false); }

        Client(String name, boolean platform) throws Exception {
            identities.bootstrap(email, PASSWORD, name, platform);
            userId = data(write("POST", "/auth/login", Map.of("email", email, "password", PASSWORD), null, null),
                    200).path("id").asText();
        }

        HttpResponse<String> get(String path) throws Exception {
            return client.send(request(path).GET().build(), HttpResponse.BodyHandlers.ofString());
        }

        HttpResponse<String> write(String method, String path, Object body, String idempotency, String etag) throws Exception {
            String token = data(get("/auth/csrf"), 200).path("token").asText();
            var request = request(path).header("Origin", ORIGIN).header("X-CSRF-TOKEN", token);
            if (idempotency != null) request.header("Idempotency-Key", idempotency);
            if (etag != null) request.header("If-Match", etag);
            var payload = body == null ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body));
            if (body != null) request.header("Content-Type", "application/json");
            return client.send(request.method(method, payload).build(), HttpResponse.BodyHandlers.ofString());
        }

        private HttpRequest.Builder request(String path) {
            return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1" + path))
                    .header("Accept", "application/json, application/problem+json");
        }
    }

    private static HttpResponse<String> command(Client actor, String path, String action, String reason, String tag, String k)
            throws Exception {
        return actor.write("POST", path + "/transitions",
                reason == null ? Map.of("action", action) : Map.of("action", action, "reason", reason), k, tag);
    }

    private static HttpResponse<String> assign(Client actor, String path, String member, String reason, String tag, String k)
            throws Exception {
        return actor.write("POST", path + "/assignments",
                reason == null ? Map.of("assigneeMembershipId", member)
                        : Map.of("assigneeMembershipId", member, "reason", reason), k, tag);
    }

    private static Map<String, String> draft(String title, String category, String priority) {
        return Map.of("title", title, "description", "Synthetic description for verification", "categoryId", category,
                "priority", priority);
    }

    private static String createSubmitted(Client actor, String tickets, String category, String title, String priority)
            throws Exception {
        var created = actor.write("POST", tickets, draft(title, category, priority), key(), null);
        String path = tickets + "/" + data(created, 201).path("id").asText();
        data(command(actor, path, "SUBMIT", null, etag(created), key()), 200);
        return path;
    }

    private static String key() { return UUID.randomUUID().toString(); }
    private static String etag(HttpResponse<?> response) { return response.headers().firstValue("ETag").orElseThrow(); }
    private static byte[] binary(String id) { return UuidBinaryTypeHandler.bytes(UUID.fromString(id)); }

    private static JsonNode data(HttpResponse<String> response, int status) {
        assertThat(response.statusCode()).as("Response: %s", response.body()).isEqualTo(status);
        return JSON.readTree(response.body()).path("data");
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class TicketTestDatabase {
        @Bean
        DataSource dataSource() {
            var database = new JdbcDataSource();
            database.setURL("jdbc:h2:mem:phase3_test;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE");
            return database;
        }

        @Bean
        @Primary
        PhaseTwoHttpTest.TestClock testClock() { return new PhaseTwoHttpTest.TestClock(); }
    }
}
