package com.casecircuit.common.health.web;

import java.time.Instant;
import java.util.Locale;

import com.casecircuit.common.health.application.HealthService;
import com.casecircuit.common.health.domain.HealthProbe;
import com.casecircuit.common.web.ApiResponse;
import com.casecircuit.common.web.RequestIdFilter;
import com.casecircuit.common.web.ServiceUnavailableException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.constraints.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class HealthController {

    private final HealthService health;
    private final String serviceName;

    public HealthController(HealthService health, @Value("${spring.application.name}") String serviceName) {
        this.health = health;
        this.serviceName = serviceName;
    }

    @GetMapping(path = "/api/v1/health", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Check application readiness or liveness", responses = {
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200",
                    description = "The application satisfies the selected probe"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400",
                    description = "Unknown probe",
                    content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class))),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "406",
                    description = "Unsupported response format",
                    content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class))),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "503",
                    description = "The application does not satisfy the selected probe",
                    content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    })
    public ApiResponse<HealthData> check(
            @RequestParam(name = "probe", defaultValue = "readiness") @Pattern(regexp = "readiness|liveness") String probe,
            HttpServletRequest request) {
        var snapshot = health.check(HealthProbe.valueOf(probe.toUpperCase(Locale.ROOT)));
        if (!snapshot.available()) {
            throw new ServiceUnavailableException();
        }
        return ApiResponse.of(new HealthData(serviceName, "UP", probe, snapshot.checkedAt()),
                RequestIdFilter.getRequestId(request));
    }

    public record HealthData(String service, String status, String probe, Instant checkedAt) {}
}
