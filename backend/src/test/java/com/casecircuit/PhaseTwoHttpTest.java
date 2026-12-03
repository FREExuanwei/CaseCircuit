package com.casecircuit;

import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.Map;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

import com.casecircuit.PhaseTwoHttpTest.EmbeddedDatabase;
import com.casecircuit.common.infrastructure.UuidBinaryTypeHandler;
import com.casecircuit.identity.application.IdentityService;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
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
@Import(EmbeddedDatabase.class)
class PhaseTwoHttpTest {
    private static final String ORIGIN = "http://127.0.0.1:5173";
    private static final String PASSWORD = "Synthetic password 2026";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired IdentityService identities;
    @Autowired TestClock clock;

    @BeforeEach
    void moveToFreshRateLimitWindow() {
        clock.advanceSeconds(61);
    }

    @Test
    void identityRequiresValidSessionsAndRevokesOtherSessionsOnPasswordChange() throws Exception {
        var first = new Session();
        var second = new Session();
        var email = email();
        assertThat(first.get("/users/me").statusCode()).isEqualTo(401);
        assertThat(first.send("POST", "/auth/login", "{\"email\":\"" + email + "\",\"password\":\"wrong\"}",
                null, ORIGIN, null).statusCode()).isEqualTo(403);
        first.register(email, "First");
        var user = first.login(email);
        second.login(email);
        assertThat(user.has("passwordHash")).isFalse();
        String hash = jdbc.queryForObject("SELECT password_hash FROM users WHERE email_key=?", String.class, email);
        assertThat(hash).startsWith("$argon2id$");
        assertThat(first.call("PATCH", "/users/me", "{\"displayName\":\"Changed\",\"platformAdmin\":true}")
                .statusCode()).isEqualTo(400);
        assertThat(data(first.call("PATCH", "/users/me", "{\"displayName\":\"Changed\"}"), 200)
                .path("displayName").asText()).isEqualTo("Changed");
        assertThat(first.call("POST", "/users/me/change-password",
                "{\"currentPassword\":\"" + PASSWORD + "\",\"newPassword\":\"A new synthetic password\"}")
                .statusCode()).isEqualTo(204);
        assertThat(first.get("/users/me").statusCode()).isEqualTo(401);
        assertThat(second.get("/users/me").statusCode()).isEqualTo(401);
    }

    @Test
    void organizationsScopeReadsWritesDeletesAndApplyRevocationImmediately() throws Exception {
        var ownerA = new Session();
        var ownerB = new Session();
        var member = new Session();
        var email = email();
        ownerA.createUser();
        ownerB.createUser();
        member.register(email, "Member");
        member.login(email);
        String a = "/tenants/" + ownerA.createTenant("alpha");
        String b = "/tenants/" + ownerB.createTenant("bravo");
        String inviteB = data(ownerB.call("POST", b + "/invitations",
                JSON.writeValueAsString(java.util.Map.of("email", email))), 201).path("id").asText();
        assertThat(ownerA.get(b).statusCode()).isEqualTo(404);
        assertThat(ownerA.get(a + "?tenant_id=" + b.substring(b.lastIndexOf('/') + 1)).statusCode()).isEqualTo(400);
        assertThat(ownerA.call("PATCH", b, "{\"name\":\"Changed\"}").statusCode()).isEqualTo(404);
        assertThat(ownerA.call("DELETE", a + "/invitations/" + inviteB, null).statusCode()).isEqualTo(404);
        var inviteA = data(ownerA.call("POST", a + "/invitations",
                JSON.writeValueAsString(java.util.Map.of("email", email))), 201);
        var joined = data(member.keyed("/invitations/accept",
                JSON.writeValueAsString(java.util.Map.of("inviteCode", inviteA.path("inviteCode").asText())),
                UUID.randomUUID().toString()), 200);
        String membership = joined.path("membership").path("id").asText();
        assertThat(data(member.get(a + "/me"), 200).path("roleCodes").toString()).isEqualTo("[\"REQUESTER\"]");
        assertThat(member.get(a + "/roles").statusCode()).isEqualTo(403);
        assertThat(member.send("GET", b, null, null, null, null).statusCode()).isEqualTo(404);
        assertThat(ownerB.call("PATCH", b + "/members/" + membership,
                "{\"status\":\"DISABLED\",\"reason\":\"test\"}").statusCode()).isEqualTo(404);
        assertThat(ownerA.call("PATCH", a + "/members/" + membership,
                "{\"status\":\"DISABLED\",\"reason\":\"test\"}").statusCode()).isEqualTo(200);
        assertThat(member.get(a + "/me").statusCode()).isEqualTo(404);
    }

    @Test
    void signupAndLoginEstablishARealSessionAndLogoutDestroysIt() throws Exception {
        var session = new Session();
        String email = email();
        session.register(email, "Logout account");
        var established = session.sessionId();
        String oldCsrf = session.csrf();
        session.login(email);
        assertThat(session.sessionId()).isNotEqualTo(established);
        assertThat(session.send("PATCH", "/users/me", "{\"displayName\":\"Bad origin\"}", session.csrf(),
                "https://other.example.test", null).statusCode()).isEqualTo(403);
        assertThat(session.send("PATCH", "/users/me", "{\"displayName\":\"Old token\"}", oldCsrf,
                ORIGIN, null).statusCode()).isEqualTo(403);
        assertThat(session.get("/users/me").statusCode()).isEqualTo(200);
        assertThat(session.call("POST", "/auth/logout", null).statusCode()).isEqualTo(204);
        assertThat(session.get("/users/me").statusCode()).isEqualTo(401);
    }

    @Test
    void platformGovernanceRevokesSessionsAndKeepsTenantAuthorityIndependent() throws Exception {
        var administrator = new Session();
        String adminEmail = email();
        identities.bootstrap(adminEmail, PASSWORD, "Platform administrator", true);
        var admin = administrator.login(adminEmail);
        var owner = new Session();
        owner.createUser();
        var ordinary = new Session();
        var account = ordinary.createUser();
        String tenant = owner.createTenant("governance");
        assertThat(ordinary.get("/platform/users").statusCode()).isEqualTo(403);
        assertThat(administrator.get("/tenants/" + tenant).statusCode()).isEqualTo(404);
        assertThat(data(administrator.get("/platform/tenants"), 200).findValue("ownerMembershipId")).isNull();
        assertThat(administrator.call("PATCH", "/platform/users/" + admin.path("id").asText(),
                "{\"status\":\"DISABLED\",\"reason\":\"Self-protection\"}").statusCode()).isEqualTo(403);
        assertThat(administrator.call("PATCH", "/platform/users/" + account.path("id").asText(),
                "{\"status\":\"DISABLED\",\"reason\":\"Account review\"}").statusCode()).isEqualTo(200);
        assertThat(ordinary.get("/users/me").statusCode()).isEqualTo(401);
        assertThat(ordinary.call("POST", "/auth/login", JSON.writeValueAsString(Map.of("email",
                account.path("email").asText(), "password", PASSWORD))).statusCode()).isEqualTo(401);
        assertThat(administrator.call("PATCH", "/platform/tenants/" + tenant,
                "{\"status\":\"DISABLED\",\"reason\":\"Organization review\"}").statusCode()).isEqualTo(200);
        assertThat(owner.get("/tenants/" + tenant).statusCode()).isEqualTo(404);
        clock.advanceSeconds(1);
        assertThat(administrator.call("PATCH", "/platform/tenants/" + tenant,
                "{\"status\":\"ACTIVE\",\"reason\":\"Review completed\"}").statusCode()).isEqualTo(200);
        assertThat(owner.get("/tenants/" + tenant).statusCode()).isEqualTo(200);
        assertThat(data(administrator.get("/platform/audit-logs"), 200).size()).isGreaterThanOrEqualTo(3);
        var firstAuditPage = JSON.readTree(administrator.get("/platform/audit-logs?limit=1").body());
        assertThat(firstAuditPage.path("data").get(0).path("detail").path("reason").asText()).isEqualTo("Review completed");
        assertThat(administrator.get("/platform/audit-logs?cursor=" + firstAuditPage.path("meta").path("nextCursor").asText())
                .statusCode()).isEqualTo(200);
    }

    @Test
    void roleRevocationOwnerTransferAndForeignKeysProtectMembershipsAcrossTenants() throws Exception {
        var owner = new Session();
        owner.createUser();
        var clerk = new Session();
        var user = clerk.createUser();
        String tenantA = owner.createTenant("orchid");
        String tenantB = owner.createTenant("cobalt");
        String a = "/tenants/" + tenantA;
        String b = "/tenants/" + tenantB;
        String memberA = join(owner, clerk, a, user.path("email").asText());
        String memberB = join(owner, clerk, b, user.path("email").asText());
        assertThat(data(owner.get(a + "/permissions?limit=80"), 200)).hasSize(36);
        assertThat(data(owner.get(a + "/roles"), 200)).hasSize(5);
        assertThat(data(clerk.get(b + "/me"), 200).path("membershipId").asText()).isEqualTo(memberB);
        assertThat(data(clerk.get(a + "/me"), 200).path("membershipId").asText()).isEqualTo(memberA);
        assertThat(owner.call("PUT", a + "/members/" + memberA + "/roles",
                "{\"roleCodes\":[\"TENANT_ADMIN\"],\"reason\":\"Delegate management\"}").statusCode()).isEqualTo(200);
        assertThat(clerk.get(a + "/members").statusCode()).isEqualTo(200);
        assertThat(clerk.get(b + "/members").statusCode()).isEqualTo(403);
        assertThat(clerk.call("PUT", a + "/members/" + memberA + "/roles",
                "{\"roleCodes\":[\"TENANT_OWNER\"],\"reason\":\"Self-management\"}").statusCode()).isEqualTo(403);

        var firstPage = JSON.readTree(owner.get(a + "/roles?limit=1").body());
        var cursor = firstPage.path("meta").path("nextCursor").asText();
        assertThat(cursor).isNotBlank();
        assertThat(owner.get(a + "/roles?limit=1&cursor=" + cursor).statusCode()).isEqualTo(200);
        assertThat(owner.get(b + "/roles?limit=1&cursor=" + cursor).statusCode()).isEqualTo(400);

        assertThat(owner.call("PUT", a + "/members/" + memberA + "/roles",
                "{\"roleCodes\":[],\"reason\":\"Revoke delegation\"}").statusCode()).isEqualTo(200);
        assertThat(clerk.get(a + "/members").statusCode()).isEqualTo(403);
        assertThat(owner.call("POST", a + "/me/leave", null).statusCode()).isEqualTo(409);
        assertThat(owner.keyed(a + "/transfer-owner", JSON.writeValueAsString(
                Map.of("membershipId", memberB, "reason", "Wrong organization")), UUID.randomUUID().toString())
                .statusCode()).isEqualTo(404);
        String body = JSON.writeValueAsString(Map.of("membershipId", memberA, "reason", "New organization owner"));
        assertThat(owner.keyed(a + "/transfer-owner", body, UUID.randomUUID().toString()).statusCode()).isEqualTo(200);
        assertThat(clerk.get(a + "/members").statusCode()).isEqualTo(200);
        assertThat(owner.get(a + "/members").statusCode()).isEqualTo(403);
        assertThat(clerk.call("POST", a + "/me/leave", null).statusCode()).isEqualTo(409);

        byte[] aId = UuidBinaryTypeHandler.bytes(UUID.fromString(tenantA));
        byte[] bMember = UuidBinaryTypeHandler.bytes(UUID.fromString(memberB));
        assertThatThrownBy(() -> jdbc.update("UPDATE tenants SET owner_member_id=? WHERE id=?", bMember, aId))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(data(clerk.get(a), 200).path("ownerMembershipId").asText()).isEqualTo(memberA);
    }

    @Test
    void invitationRedemptionIsSingleUseAndRetriesReturnTheSameReceipt() throws Exception {
        var issuer = new Session();
        issuer.createUser();
        var recipient = new Session();
        String email = recipient.createUser().path("email").asText();
        var secondSession = new Session();
        secondSession.login(email);
        String tenant = "/tenants/" + issuer.createTenant("concurrency");
        var invitation = data(issuer.call("POST", tenant + "/invitations", JSON.writeValueAsString(Map.of("email", email))), 201);
        var code = invitation.path("inviteCode").asText();
        assertThat(data(issuer.get(tenant + "/invitations"), 200).findValue("inviteCode")).isNull();
        var other = new Session();
        other.createUser();
        var input = JSON.writeValueAsString(Map.of("inviteCode", code));
        assertThat(other.keyed("/invitations/accept", input, UUID.randomUUID().toString()).statusCode()).isEqualTo(404);
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            String firstKey = UUID.randomUUID().toString();
            String secondKey = UUID.randomUUID().toString();
            var first = workers.submit(() -> recipient.keyed("/invitations/accept", input, firstKey));
            var second = workers.submit(() -> secondSession.keyed("/invitations/accept", input, secondKey));
            var one = first.get();
            var two = second.get();
            assertThat(List.of(one.statusCode(), two.statusCode())).containsExactlyInAnyOrder(200, 404);
            var winningSession = one.statusCode() == 200 ? recipient : secondSession;
            String winningKey = one.statusCode() == 200 ? firstKey : secondKey;
            assertThat(data(winningSession.keyed("/invitations/accept", input, winningKey), 200))
                    .isEqualTo(data(one.statusCode() == 200 ? one : two, 200));
        }
        assertThat(data(issuer.get(tenant + "/members"), 200)).hasSize(2);
    }

    @Test
    void repeatedWrongPasswordsAreRateLimitedAndSamePasswordsHaveDifferentSalts() throws Exception {
        var first = new Session();
        var second = new Session();
        var one = first.createUser();
        var two = second.createUser();
        var firstHash = jdbc.queryForObject("SELECT password_hash FROM users WHERE email_key=?", String.class,
                one.path("email").asText());
        var secondHash = jdbc.queryForObject("SELECT password_hash FROM users WHERE email_key=?", String.class,
                two.path("email").asText());
        assertThat(firstHash).startsWith("$argon2id$").isNotEqualTo(secondHash);
        var wrong = new Session();
        String email = email();
        String body = JSON.writeValueAsString(Map.of("email", email, "password", "Wrong password 2026"));
        for (int attempt = 0; attempt < 8; attempt++) {
            assertThat(wrong.call("POST", "/auth/login", body).statusCode()).isEqualTo(401);
        }
        var limited = wrong.call("POST", "/auth/login", body);
        assertThat(limited.statusCode()).isEqualTo(429);
        assertThat(limited.headers().firstValue("Retry-After")).contains("60");
    }

    @Test
    void absoluteSessionDeadlineAppliesEvenWhenTheServletSessionIsStillActive() throws Exception {
        var session = new Session();
        session.createUser();
        clock.advanceSeconds(8 * 60 * 60 - 1);
        assertThat(session.get("/users/me").statusCode()).isEqualTo(200);
        clock.advanceSeconds(1);
        assertThat(session.get("/users/me").statusCode()).isEqualTo(401);
    }

    private String join(Session issuer, Session recipient, String tenant, String email) throws Exception {
        var invitation = data(issuer.call("POST", tenant + "/invitations", JSON.writeValueAsString(Map.of("email", email))), 201);
        return data(recipient.keyed("/invitations/accept",
                JSON.writeValueAsString(Map.of("inviteCode", invitation.path("inviteCode").asText())),
                UUID.randomUUID().toString()), 200).path("membership").path("id").asText();
    }

    private static String email() { return UUID.randomUUID() + "@example.test"; }

    private static JsonNode data(HttpResponse<String> response, int status) {
        assertThat(response.statusCode()).as("Response: %s", response.body()).isEqualTo(status);
        return JSON.readTree(response.body()).path("data");
    }

    private class Session {
        private final CookieManager cookies = new CookieManager();
        private final HttpClient client = HttpClient.newBuilder().cookieHandler(cookies).build();

        String sessionId() { return cookies.getCookieStore().getCookies().stream()
                .filter(cookie -> cookie.getName().equals("CASECIRCUIT_TEST_SESSION")).findFirst().orElseThrow().getValue(); }

        JsonNode createUser() throws Exception {
            var email = email();
            register(email, "Sample account");
            return login(email);
        }

        void register(String email, String name) throws Exception {
            data(call("POST", "/auth/register", JSON.writeValueAsString(
                    java.util.Map.of("email", email, "password", PASSWORD, "displayName", name))), 201);
        }

        JsonNode login(String email) throws Exception {
            return data(call("POST", "/auth/login", JSON.writeValueAsString(
                    java.util.Map.of("email", email, "password", PASSWORD))), 200);
        }

        String createTenant(String prefix) throws Exception {
            var key = UUID.randomUUID().toString();
            var body = JSON.writeValueAsString(java.util.Map.of(
                    "slug", prefix + "-" + key, "name", prefix, "reportZone", "Asia/Shanghai"));
            var tenant = data(keyed("/tenants", body, key), 201);
            assertThat(data(keyed("/tenants", body, key), 201)).isEqualTo(tenant);
            return tenant.path("id").asText();
        }

        HttpResponse<String> get(String path) throws Exception { return send("GET", path, null, null, null, null); }

        HttpResponse<String> call(String method, String path, String body) throws Exception {
            return send(method, path, body, csrf(), ORIGIN, null);
        }

        HttpResponse<String> keyed(String path, String body, String key) throws Exception {
            return send("POST", path, body, csrf(), ORIGIN, key);
        }

        String csrf() throws Exception { return data(get("/auth/csrf"), 200).path("token").asText(); }

        HttpResponse<String> send(String method, String path, String body, String csrf, String origin, String key)
                throws Exception {
            var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1" + path))
                    .header("Accept", "application/json, application/problem+json");
            if (csrf != null) request.header("X-CSRF-TOKEN", csrf);
            if (origin != null) request.header("Origin", origin);
            if (key != null) request.header("Idempotency-Key", key);
            if (body != null) request.header("Content-Type", "application/json");
            return client.send(request.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class EmbeddedDatabase {
        @Bean
        DataSource dataSource() {
            var dataSource = new JdbcDataSource();
            dataSource.setURL("jdbc:h2:mem:phase2_test;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE");
            return dataSource;
        }

        @Bean
        @Primary
        TestClock testClock() { return new TestClock(); }
    }

    static class TestClock extends Clock {
        private final AtomicReference<Instant> instant = new AtomicReference<>(Instant.parse("2026-11-30T00:00:00Z"));
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(instant(), zone); }
        @Override public Instant instant() { return instant.get(); }
        void advanceSeconds(long seconds) { instant.updateAndGet(value -> value.plusSeconds(seconds)); }
    }
}
