package com.casecircuit;

import java.nio.ByteBuffer;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;

import com.casecircuit.notification.application.NotificationDelivery;
import com.casecircuit.notification.persistence.NotificationMapper;
import com.casecircuit.sla.application.SlaScheduler;
import com.casecircuit.sla.persistence.SlaMapper;
import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Signature;
import org.apache.ibatis.session.ResultHandler;
import org.apache.ibatis.session.RowBounds;
import tools.jackson.databind.json.JsonMapper;

/** Test-only barriers at actual DB operations, controlled only through this isolated process's stdin. */
@Intercepts({
    @Signature(type = Executor.class, method = "query",
            args = {MappedStatement.class, Object.class, RowBounds.class, ResultHandler.class}),
    @Signature(type = Executor.class, method = "update", args = {MappedStatement.class, Object.class})
})
final class PhaseSevenReliability implements Interceptor {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final AtomicReference<Barrier> barrier = new AtomicReference<>();
    private CompletableFuture<Integer> current;

    private record Barrier(String statement, UUID event, CountDownLatch reached, CountDownLatch released) {
        Barrier(String statement, UUID event) { this(statement, event, new CountDownLatch(1), new CountDownLatch(1)); }

        boolean matches(String mapped, Object args) {
            return statement.equals(mapped) && (event == null || args instanceof Map<?, ?> binding
                    && event.equals(binding.get("eventId")));
        }

        void await() throws InterruptedException {
            if (!reached.await(12, TimeUnit.SECONDS)) throw new IllegalStateException("Database operation did not reach barrier");
        }
    }

    @Override
    public Object intercept(Invocation invocation) throws Throwable {
        var result = invocation.proceed();
        var pause = barrier.get();
        var mapped = (MappedStatement) invocation.getArgs()[0];
        if (pause != null && pause.matches(mapped.getId(), invocation.getArgs()[1])
                && barrier.compareAndSet(pause, null)) {
            activePause = pause;
            pause.reached().countDown();
            if (!pause.released().await(15, TimeUnit.SECONDS)) throw new IllegalStateException("Acceptance barrier expired");
        }
        return result;
    }

    private volatile Barrier activePause;

    void run(String[] fields, DataSource db, PhaseFourBrowserApplication.BrowserClock clock,
             SlaScheduler sla, NotificationDelivery outbox) throws Exception {
        switch (fields[1]) {
            case "advance" -> {
                long seconds = Long.parseLong(fields[2]);
                if (seconds < 0 || seconds > 14_400) throw new IllegalArgumentException("Invalid clock advance");
                clock.advance(seconds);
            }
            case "scan-hold" -> start(new Barrier(SlaMapper.class.getName() + ".due", null), sla::runOnce);
            case "outbox-hold" -> start(new Barrier(NotificationMapper.class.getName() + ".due", null), outbox::runOnce);
            case "release" -> {
                if (current == null || activePause == null) throw new IllegalStateException("No active worker");
                activePause.released().countDown();
                result(fields[0], current.get(12, TimeUnit.SECONDS));
                current = null;
                activePause = null;
            }
            case "outbox" -> result(fields[0], outbox.runOnce());
            case "crash-delivery" -> {
                var ticket = UUID.fromString(fields[2]);
                var event = pendingAssignment(db, ticket);
                start(new Barrier(NotificationMapper.class.getName() + ".deliver", event), outbox::runOnce);
            }
            case "counts" -> result(fields[0], counts(db, UUID.fromString(fields[2])));
            default -> throw new IllegalArgumentException("Unknown test instruction");
        }
    }

    private void start(Barrier pause, java.util.function.Supplier<Integer> task) throws Exception {
        if (current != null || !barrier.compareAndSet(null, pause)) throw new IllegalStateException("Worker already active");
        current = CompletableFuture.supplyAsync(task);
        pause.await();
    }

    private static void result(String token, Object value) throws Exception {
        System.out.println("CASE_RESULT " + token + " " + JSON.writeValueAsString(value));
    }

    private static UUID pendingAssignment(DataSource db, UUID ticket) throws Exception {
        try (var connection = db.getConnection();
             var statement = connection.prepareStatement("SELECT id FROM notification_outbox WHERE ticket_id=?"
                     + " AND status='PENDING' AND event_type='TICKET_ASSIGNED'")) {
            statement.setBytes(1, bytes(ticket));
            try (var row = statement.executeQuery()) {
                if (!row.next()) throw new IllegalStateException("No pending fixture assignment");
                var buffer = ByteBuffer.wrap(row.getBytes(1));
                var event = new UUID(buffer.getLong(), buffer.getLong());
                if (row.next()) throw new IllegalStateException("Ambiguous fixture assignment");
                return event;
            }
        }
    }

    private static Map<String, Long> counts(DataSource db, UUID ticket) throws Exception {
        var metric = new LinkedHashMap<String, Long>();
        var tables = new LinkedHashMap<String, String>();
        tables.put("responseBreaches", "sla_milestones m JOIN ticket_sla_cycles c ON m.tenant_id=c.tenant_id AND m.cycle_id=c.id"
                + " WHERE c.ticket_id=? AND m.kind='BREACH' AND m.metric='RESPONSE'");
        tables.put("resolutionBreaches", "sla_milestones m JOIN ticket_sla_cycles c ON m.tenant_id=c.tenant_id AND m.cycle_id=c.id"
                + " WHERE c.ticket_id=? AND m.kind='BREACH' AND m.metric='RESOLUTION'");
        tables.put("slaEvents", "notification_outbox WHERE ticket_id=? AND event_type='SLA_BREACH'");
        tables.put("pendingAssignments", "notification_outbox WHERE ticket_id=? AND event_type='TICKET_ASSIGNED' AND status='PENDING'");
        tables.put("processedAssignments", "notification_outbox WHERE ticket_id=? AND event_type='TICKET_ASSIGNED' AND status='PROCESSED'");
        tables.put("assignmentNotices", "notifications n JOIN notification_outbox o ON n.tenant_id=o.tenant_id AND n.outbox_id=o.id"
                + " WHERE o.ticket_id=? AND o.event_type='TICKET_ASSIGNED'");
        tables.put("history", "ticket_status_histories WHERE ticket_id=?");
        tables.put("audit", "audit_logs WHERE target_id=? AND target_type='TICKET'");
        try (var connection = db.getConnection()) {
            for (var entry : tables.entrySet()) {
                try (var statement = connection.prepareStatement("SELECT COUNT(*) FROM " + entry.getValue())) {
                    statement.setBytes(1, bytes(ticket));
                    try (var row = statement.executeQuery()) {
                        if (!row.next()) throw new IllegalStateException("Fixture count missing");
                        metric.put(entry.getKey(), row.getLong(1));
                    }
                }
            }
        }
        return metric;
    }

    private static byte[] bytes(UUID id) {
        return ByteBuffer.allocate(16).putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).array();
    }
}
