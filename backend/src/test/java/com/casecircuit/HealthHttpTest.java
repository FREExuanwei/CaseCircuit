package com.casecircuit;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.availability.AvailabilityChangeEvent;
import org.springframework.boot.availability.ReadinessState;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("dev")
class HealthHttpTest {

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3))
            .build();
    private final JsonMapper json = JsonMapper.builder().build();

    @LocalServerPort
    private int port;

    @Autowired
    private ConfigurableApplicationContext context;

    @Test
    void reportsReadyApplicationWithCorrelatedRequestId() throws Exception {
        Instant beforeRequest = Instant.now();
        var response = get("/api/v1/health");
        JsonNode body = json.readTree(response.body());

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(
                value -> assertThat(value).startsWith("application/json"));
        assertThat(response.headers().firstValue("Cache-Control")).hasValue("no-store");
        assertThat(body.at("/data/service").stringValue()).isEqualTo("casecircuit-api");
        assertThat(body.at("/data/status").stringValue()).isEqualTo("UP");
        assertThat(body.at("/data/probe").stringValue()).isEqualTo("readiness");
        assertThat(Instant.parse(body.at("/data/checkedAt").stringValue())).isBetween(beforeRequest, Instant.now());
        assertThat(body.path("data").has("database")).isFalse();
        assertThat(response.headers().firstValue("X-Request-Id")).hasValue(body.at("/meta/requestId").stringValue());
        assertThat(body.at("/meta/requestId").stringValue()).isNotBlank();
    }

    @Test
    void rejectsAnUnsupportedProbeWithAValidationProblem() throws Exception {
        var response = get("/api/v1/health?probe=unknown");
        JsonNode problem = assertProblem(response, 400, "VALIDATION_ERROR");

        assertThat(problem.at("/errors/0/field").stringValue()).isEqualTo("probe");
        assertThat(problem.path("instance").stringValue()).isEqualTo("/api/v1/health");
    }

    @Test
    void rejectsAnUnsupportedAcceptHeaderWithoutReportingAServerFailure() throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/health"))
                .timeout(Duration.ofSeconds(5))
                .header("Accept", "text/plain")
                .GET()
                .build();
        assertProblem(http.send(request, HttpResponse.BodyHandlers.ofString()), 406, "NOT_ACCEPTABLE");
    }

    @Test
    void livenessRemainsUpWhileTheApplicationRefusesTraffic() throws Exception {
        AvailabilityChangeEvent.publish(context, ReadinessState.REFUSING_TRAFFIC);
        try {
            assertProblem(get("/api/v1/health"), 503, "DEPENDENCY_UNAVAILABLE");
            var live = get("/api/v1/health?probe=liveness");
            assertThat(live.statusCode()).isEqualTo(200);
            assertThat(json.readTree(live.body()).at("/data/probe").stringValue()).isEqualTo("liveness");
        } finally {
            AvailabilityChangeEvent.publish(context, ReadinessState.ACCEPTING_TRAFFIC);
        }

        assertThat(get("/api/v1/health").statusCode()).isEqualTo(200);
    }

    @Test
    void deniesUnlistedApiRoutesWithAProblemResponse() throws Exception {
        assertProblem(get("/api/v1/tickets"), 401, "AUTH_REQUIRED");
    }

    @Test
    void devSwaggerDocumentsTheHealthContract() throws Exception {
        var response = get("/v3/api-docs");

        assertThat(response.statusCode()).isEqualTo(200);
        var specification = json.readTree(response.body());
        assertThat(specification.path("openapi").stringValue()).startsWith("3.1.");
        var responses = specification.path("paths").path("/api/v1/health").path("get").path("responses");
        assertThat(responses.has("200")).isTrue();
        assertThat(responses.path("400").path("content").has("application/problem+json")).isTrue();
        assertThat(responses.path("503").path("content").has("application/problem+json")).isTrue();
    }

    private HttpResponse<String> get(String path) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(5))
                .GET()
                .build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode assertProblem(HttpResponse<String> response, int status, String code) {
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(
                value -> assertThat(value).startsWith("application/problem+json"));
        JsonNode problem = json.readTree(response.body());
        assertThat(problem.path("status").asInt()).isEqualTo(status);
        assertThat(problem.path("code").stringValue()).isEqualTo(code);
        assertThat(problem.path("requestId").stringValue()).isNotBlank();
        assertThat(response.headers().firstValue("X-Request-Id")).hasValue(problem.path("requestId").stringValue());
        return problem;
    }
}
