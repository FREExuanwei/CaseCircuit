package com.casecircuit;

import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import java.util.UUID;

import com.casecircuit.common.infrastructure.UuidBinaryTypeHandler;
import com.casecircuit.identity.application.IdentityService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("phase2-test")
@Import(PhaseTwoBrowserApplication.BrowserDatabase.class)
class ClosedRegistrationHttpTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String SYNTHETIC_PASSWORD = "Synthetic phase seven password";
    // This synthetic fixture was generated with the formerly locked Bouncy Castle 1.84.
    private static final String LEGACY_HASH = "$argon2id$v=19$m=19456,t=2,p=1$Q2FzZUNpcmN1aXQtZml4dA$Hu3iLxhTl5lJyHcMiLy1z/1TolTIxhRebAb9VJ5gMj8";

    @LocalServerPort int port;
    @Autowired IdentityService identities;
    @Autowired JdbcTemplate jdbc;

    @Test
    void defaultRegistrationPolicyRejectsUnauthenticatedSignups() throws Exception {
        var json = JsonMapper.builder().build();
        var client = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
        var root = "http://127.0.0.1:" + port + "/api/v1/auth/";
        var policy = client.send(HttpRequest.newBuilder(URI.create(root + "registration")).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(json.readTree(policy.body()).path("data").path("enabled").asBoolean()).isFalse();
        var csrf = client.send(HttpRequest.newBuilder(URI.create(root + "csrf")).build(), HttpResponse.BodyHandlers.ofString());
        var token = json.readTree(csrf.body()).path("data").path("token").asText();
        var register = client.send(HttpRequest.newBuilder(URI.create(root + "register"))
                .header("Content-Type", "application/json")
                .header("Origin", "http://127.0.0.1:5173")
                .header("X-CSRF-TOKEN", token)
                .POST(HttpRequest.BodyPublishers.ofString("""
                        {"email":"closed-registration@example.test","displayName":"Synthetic","password":"Long synthetic phrase"}
                        """)).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(register.statusCode()).isEqualTo(400);
        assertThat(json.readTree(register.body()).path("code").asText()).isEqualTo("REGISTRATION_UNAVAILABLE");
    }

    @Test
    void existingPasswordHashesRemainUsableAndAttachmentsStayClosedWithoutAScanner() throws Exception {
        var client = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
        String email = UUID.randomUUID() + "@example.test";
        identities.bootstrap(email, SYNTHETIC_PASSWORD, "Synthetic legacy actor", false);
        assertThat(jdbc.update("UPDATE users SET password_hash=? WHERE email_key=?", LEGACY_HASH, email)).isEqualTo(1);
        var login = write(client, "/auth/login", JSON.writeValueAsString(Map.of("email", email, "password", SYNTHETIC_PASSWORD)),
                "application/json", false);
        assertThat(login.statusCode()).isEqualTo(200);

        var created = write(client, "/tenants", JSON.writeValueAsString(Map.of("name", "Synthetic restricted tenant",
                "slug", "restricted-" + UUID.randomUUID(), "reportZone", "UTC")), "application/json", true);
        assertThat(created.statusCode()).isEqualTo(201);
        var tenant = JSON.readTree(created.body()).path("data");
        var tenantPath = "/tenants/" + tenant.path("id").asText();
        var draft = write(client, tenantPath + "/tickets", "{}", "application/json", true);
        assertThat(draft.statusCode()).isEqualTo(201);
        var ticket = JSON.readTree(draft.body()).path("data").path("id").asText();
        var ticketPath = tenantPath + "/tickets/" + ticket;
        var attachmentPath = ticketPath + "/attachments";
        String attachment = UUID.randomUUID().toString();
        jdbc.update("""
                INSERT INTO ticket_attachments
                    (id,tenant_id,ticket_id,uploaded_by,storage_key,display_name,content_type,byte_size,content_sha256,
                     visibility,status,created_at,scanned_at)
                VALUES (?,?,?,?,?,'synthetic-existing.txt','text/plain',1,?,'PUBLIC','AVAILABLE',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
                """, id(attachment), id(tenant.path("id").asText()), id(ticket), id(tenant.path("ownerMembershipId").asText()),
                UUID.randomUUID().toString(), new byte[32]);

        assertDisabled(get(client, attachmentPath));
        assertDisabled(get(client, attachmentPath + '/' + attachment + "/content"));
        var multipart = "--casecircuit-test\r\nContent-Disposition: form-data; name=\"visibility\"\r\n\r\nPUBLIC\r\n"
                + "--casecircuit-test\r\nContent-Disposition: form-data; name=\"file\"; filename=\"synthetic.txt\"\r\n"
                + "Content-Type: text/plain\r\n\r\nSynthetic attachment\r\n--casecircuit-test--\r\n";
        assertDisabled(write(client, attachmentPath, multipart, "multipart/form-data; boundary=casecircuit-test", false));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ticket_attachments WHERE ticket_id=?", Integer.class, id(ticket)))
                .isEqualTo(1);
        assertThat(get(client, ticketPath).statusCode()).isEqualTo(200);
    }

    private static byte[] id(String value) { return UuidBinaryTypeHandler.bytes(UUID.fromString(value)); }

    private static void assertDisabled(HttpResponse<String> response) {
        assertThat(response.statusCode()).isEqualTo(503);
        assertThat(JSON.readTree(response.body()).path("code").asText()).isEqualTo("ATTACHMENTS_DISABLED");
    }

    private HttpResponse<String> get(HttpClient client, String path) throws Exception {
        return client.send(HttpRequest.newBuilder(url(path)).build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> write(HttpClient client, String path, String body, String contentType, boolean idempotent)
            throws Exception {
        var token = JSON.readTree(get(client, "/auth/csrf").body()).path("data").path("token").asText();
        var request = HttpRequest.newBuilder(url(path)).header("Origin", "http://127.0.0.1:5173")
                .header("Content-Type", contentType).header("X-CSRF-TOKEN", token);
        if (idempotent) request.header("Idempotency-Key", UUID.randomUUID().toString());
        return client.send(request.POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    private URI url(String path) { return URI.create("http://127.0.0.1:" + port + "/api/v1" + path); }
}
