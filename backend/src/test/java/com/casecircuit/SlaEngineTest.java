package com.casecircuit;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import javax.sql.DataSource;

import com.casecircuit.common.infrastructure.UuidBinaryTypeHandler;
import com.casecircuit.common.web.ApiFailure;
import com.casecircuit.identity.application.IdentityService;
import com.casecircuit.sla.application.SlaManagement;
import com.casecircuit.sla.application.SlaManagement.CalendarInput;
import com.casecircuit.sla.application.SlaManagement.PolicyInput;
import com.casecircuit.sla.application.SlaScheduler;
import com.casecircuit.sla.domain.WorkCalendar.Interval;
import com.casecircuit.sla.persistence.SlaMapper;
import com.casecircuit.tenant.application.Organizations;
import com.casecircuit.tenant.application.TenantContext;
import com.casecircuit.ticket.application.TicketCatalog;
import com.casecircuit.ticket.application.TicketCommands;
import com.casecircuit.ticket.application.TicketViews;
import com.casecircuit.ticket.domain.TicketWorkflow.Action;
import com.casecircuit.ticket.domain.TicketWorkflow.Priority;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(properties = {"casecircuit.sla.scheduler.enabled=false", "casecircuit.registration-enabled=false"})
@ActiveProfiles("phase2-test")
@Import(SlaEngineTest.Database.class)
class SlaEngineTest {
    private static final String PASSWORD = "Synthetic engine tenancy 2601";
    private static final List<Interval> DAY = List.of(new Interval("00:00", "24:00"));

    @Autowired IdentityService identities;
    @Autowired Organizations organizations;
    @Autowired TenantContext scope;
    @Autowired TicketCatalog catalog;
    @Autowired TicketCommands tickets;
    @Autowired SlaManagement management;
    @Autowired SlaMapper mapper;
    @Autowired SlaScheduler scheduler;
    @Autowired JdbcTemplate jdbc;
    @Autowired PhaseTwoHttpTest.TestClock clock;

    UUID tenant;
    UUID category;

    @BeforeEach
    void createSyntheticTenant() {
        clock.advanceSeconds(61);
        String email = key() + "@example.test";
        MDC.put("requestId", "test-" + key());
        identities.bootstrap(email, PASSWORD, "Synthetic SLA Scope", false);
        var actor = identities.login(email, PASSWORD, "127.0.0.1").principal();
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(actor, null, List.of()));
        tenant = organizations.create("engine-" + key(), "Synthetic SLA Engine", "UTC", key()).id();
        scope.bind(tenant);
        category = catalog.create("FIXTURE", "Synthetic category").id();
    }

    @AfterEach
    void clearRequestContext() {
        scope.clear();
        SecurityContextHolder.clearContext();
        MDC.remove("requestId");
    }

    @Test
    void rebasingUsesTheOriginalSubmissionAndKeepsPreviouslyRecordedWarnings() {
        UUID calendar = alwaysOpen();
        policy(Priority.P3, 1, calendar, 10, 60);
        var target = policy(Priority.P2, 1, calendar, 7, 30);
        var ticket = submit();
        var original = mapper.cycle(tenant, ticket.id(), 1);

        clock.advanceSeconds(480);
        scheduler.runOnce();
        tickets.triage(ticket.id(), ticket.version(), Priority.P2, null, "Synthetic priority rebase");
        var current = mapper.cycle(tenant, ticket.id(), 1);

        assertThat(current.id()).isEqualTo(original.id());
        assertThat(current.policyId()).isEqualTo(target.id());
        assertThat(current.responseDueAt()).isEqualTo(original.openedAt().plusMinutes(7));
        assertThat(current.responseBreachedAt()).isEqualTo(current.responseDueAt());
        assertThat(mapper.milestones(tenant, current.id())).extracting(SlaMapper.Milestone::kind)
                .containsExactlyInAnyOrder("WARNING", "BREACH");
        assertThat(outboxCount(ticket.id())).isEqualTo(2);
    }

    @Test
    void disablingPolicyAdvancesRevisionAndLeavesPreviouslyPinnedCyclesIntact() {
        var pinned = mapper.activePolicy(tenant, "P3");
        var existing = submit();
        var disable = new PolicyInput(Priority.P3, 1, null, null, null, null, null, false);
        String command = key();

        var inactive = management.publishPolicy(disable, command);
        assertThat(inactive.revision()).isEqualTo(2);
        assertThat(inactive.active()).isFalse();
        assertThat(management.publishPolicy(disable, command)).isEqualTo(inactive);
        assertThat(mapper.activePolicy(tenant, "P3")).isNull();
        assertThat(mapper.cycle(tenant, existing.id(), 1).policyId()).isEqualTo(pinned.id());
        assertThat(mapper.cycle(tenant, submit().id(), 1)).isNull();
        assertThatThrownBy(() -> policy(Priority.P3, 1, pinned.calendarId(), 20, 60))
                .isInstanceOfSatisfying(ApiFailure.class, failure -> assertThat(failure.code()).isEqualTo("REVISION_CONFLICT"));
        assertThat(policy(Priority.P3, 2, pinned.calendarId(), 20, 60).revision()).isEqualTo(3);
    }

    @Test
    void scheduledFailureRollsBackMilestonesAndRetriesFromTheDurableCheckTime() {
        policy(Priority.P3, 1, alwaysOpen(), 1, 2);
        var ticket = submit();
        clock.advanceSeconds(121);
        jdbc.execute("ALTER TABLE notification_outbox ADD CONSTRAINT test_sla_retry CHECK (event_type <> 'SLA_BREACH') NOCHECK");
        try {
            scheduler.runOnce();
            var failed = mapper.cycle(tenant, ticket.id(), 1);
            assertThat(failed.failureCount()).isEqualTo(1);
            assertThat(failed.nextCheckAt()).isAfter(failed.openedAt().plusSeconds(121));
            assertThat(mapper.milestones(tenant, failed.id())).isEmpty();
            assertThat(outboxCount(ticket.id())).isZero();
        } finally {
            jdbc.execute("ALTER TABLE notification_outbox DROP CONSTRAINT test_sla_retry");
        }
        scheduler.runOnce();
        assertThat(outboxCount(ticket.id())).isZero();
        clock.advanceSeconds(30);
        scheduler.runOnce();
        scheduler.runOnce();

        var recovered = mapper.cycle(tenant, ticket.id(), 1);
        assertThat(recovered.failureCount()).isZero();
        assertThat(recovered.nextCheckAt()).isNull();
        assertThat(mapper.milestones(tenant, recovered.id())).hasSize(2);
        assertThat(outboxCount(ticket.id())).isEqualTo(2);
    }

    private SlaManagement.PolicyView policy(Priority priority, int revision, UUID calendar, int response, int resolution) {
        return management.publishPolicy(new PolicyInput(priority, revision, "Synthetic policy", calendar, response,
                resolution, 80, true), key());
    }

    private UUID alwaysOpen() {
        return management.publishCalendar(new CalendarInput("always", 0, "UTC",
                Map.of(1, DAY, 2, DAY, 3, DAY, 4, DAY, 5, DAY, 6, DAY, 7, DAY), List.of()), key()).id();
    }

    private TicketViews.Ticket submit() {
        var draft = tickets.create(new TicketCommands.Draft("Synthetic request", "Synthetic details", category, Priority.P3), key());
        return tickets.transition(draft.id(), draft.version(), Action.SUBMIT, null, null, key());
    }

    private int outboxCount(UUID ticketId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM notification_outbox WHERE ticket_id = ? AND event_type IN ('SLA_WARNING','SLA_BREACH')",
                Integer.class, UuidBinaryTypeHandler.bytes(ticketId));
    }

    private static String key() { return UUID.randomUUID().toString(); }

    @TestConfiguration(proxyBeanMethods = false)
    static class Database {
        @Bean DataSource dataSource() {
            var database = new JdbcDataSource();
            database.setURL("jdbc:h2:mem:sla_engine_test;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE");
            return database;
        }

        @Bean @Primary PhaseTwoHttpTest.TestClock engineClock() { return new PhaseTwoHttpTest.TestClock(); }
    }
}
