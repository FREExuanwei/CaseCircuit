package com.casecircuit;

import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.OfflineConnection;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PhaseFourMigrationTest {
    private static final String PHASE_TWO = "db/changelog/phase-2.sql";
    private static final String PHASE_THREE = "db/changelog/phase-3.sql";
    private static final String PHASE_FOUR = "db/changelog/phase-4.sql";
    static final String NOW = "TIMESTAMP '2026-12-02 04:00:00.123456'";

    @Test
    void upgradesFromPhaseTwoThroughPhaseFourWithoutChangingHistoryOrTicketData() throws Exception {
        String url = databaseUrl();
        try (var connection = DriverManager.getConnection(url)) {
            update(url, PHASE_TWO);
            addOrganization(connection, 1);
            var phaseTwoHistory = history(connection);
            assertThat(phaseTwoHistory).hasSize(15);
            update(url, PHASE_THREE);
            addTicket(connection, 1);
            var oldHistory = history(connection);
            assertThat(oldHistory).hasSize(21).startsWith(phaseTwoHistory.toArray(String[]::new));

            update(url, PHASE_FOUR);
            update(url, PHASE_FOUR);

            assertThat(history(connection)).hasSize(27).startsWith(oldHistory.toArray(String[]::new));
            assertThat(count(connection, "SELECT COUNT(*) FROM tenants WHERE id=" + id(1))).isEqualTo(1);
            assertThat(count(connection, "SELECT COUNT(*) FROM tickets WHERE tenant_id=" + id(1)
                    + " AND number=1 AND title='Synthetic request' AND status='SUBMITTED' AND version=2")).isEqualTo(1);
            assertThat(count(connection, "SELECT COUNT(*) FROM ticket_sla_cycles")).isZero();
        }
    }

    @Test
    void freshSchemaRejectsCrossTenantLinksAndDuplicateCurrentFacts() throws Exception {
        String url = databaseUrl();
        try (var connection = DriverManager.getConnection(url)) {
            for (String prior : List.of(PHASE_TWO, PHASE_THREE, PHASE_FOUR)) update(url, prior);
            for (int tenant : new int[]{1, 2}) {
                addOrganization(connection, tenant);
                addTicket(connection, tenant);
                addCalendar(connection, tenant, tenant * 10 + 4);
            }
            assertThat(history(connection)).hasSize(27);

            reject(connection, "INSERT INTO business_calendar_exceptions (tenant_id,calendar_id,local_business_date,intervals)"
                    + " VALUES (" + id(1) + ',' + id(24) + ",DATE '2026-12-02','[]')");
            reject(connection, policy(1, 15, 24, 1));
            execute(connection, policy(1, 15, 14, 1));
            execute(connection, policy(2, 25, 24, 1));
            reject(connection, policy(1, 16, 14, 2));
            execute(connection, "UPDATE sla_policies SET retired_at = effective_at WHERE id=" + id(15));
            execute(connection, policy(1, 16, 14, 2));

            reject(connection, cycle(1, 17, 23, 16, 1));
            reject(connection, cycle(1, 17, 13, 25, 1));
            execute(connection, cycle(1, 17, 13, 16, 1));
            reject(connection, cycle(1, 18, 13, 16, 1));
            reject(connection, cycle(1, 18, 13, 16, 2));
            execute(connection, "UPDATE ticket_sla_cycles SET ended_at = opened_at, end_kind='RESOLVED' WHERE id=" + id(17));
            execute(connection, cycle(1, 18, 13, 16, 2));
            assertThat(count(connection, "SELECT COUNT(*) FROM ticket_sla_cycles WHERE open_slot=1")).isEqualTo(1);

            reject(connection, milestone(2, 29, 18));
            execute(connection, milestone(1, 19, 18));
            reject(connection, milestone(1, 20, 18));
            reject(connection, outbox(2, 30, 13));
            execute(connection, outbox(1, 30, 13));
            reject(connection, outbox(1, 31, 13));
            execute(connection, outbox(2, 31, 23));
            assertThat(count(connection, "SELECT COUNT(*) FROM notification_outbox WHERE status='PENDING'")).isEqualTo(2);
        }
    }

    @Test
    void rendersOnlyPhaseFourDdlForMySqlWithoutJdbc(@TempDir Path temp) throws Exception {
        var csv = temp.resolve("mysql-history.csv").toAbsolutePath().toString().replace('\\', '/');
        String url = "offline:mysql?version=9.7.2&changeLogFile=" + csv;
        var contexts = new Contexts();
        var labels = new LabelExpression();
        try (var resources = new ClassLoaderResourceAccessor()) {
            for (String predecessor : List.of(PHASE_TWO, PHASE_THREE)) {
                try (var migration = new Liquibase(predecessor, resources, new OfflineConnection(url, resources))) {
                    migration.changeLogSync(contexts, labels, new StringWriter());
                }
            }
            var output = new StringWriter();
            try (var migration = new Liquibase(PHASE_FOUR, resources, new OfflineConnection(url, resources))) {
                migration.validate();
                migration.update(contexts, labels, output);
            }
            String sql = output.toString();
            assertThat(sql.lines().filter(line -> line.startsWith("CREATE TABLE ")).count()).isEqualTo(6);
            assertThat(sql).contains("CREATE TABLE business_calendars", "CREATE TABLE notification_outbox", "ENGINE=InnoDB")
                    .doesNotContain("phase2-", "phase3-", "CREATE DATABASE", "CREATE USER", "DROP TABLE", "ALTER TABLE");
            Files.writeString(Path.of("target", "phase4-mysql-9.7.2.sql"), sql);
        }
    }

    static String databaseUrl() {
        return "jdbc:h2:mem:phase4_" + UUID.randomUUID() + ";MODE=MySQL";
    }

    static void update(String url, String path) throws Exception {
        try (var connection = DriverManager.getConnection(url);
             var resources = new ClassLoaderResourceAccessor();
             var migration = new Liquibase(path, resources, new JdbcConnection(connection))) {
            migration.validate();
            migration.update(new Contexts());
        }
    }

    static List<String> history(Connection connection) throws SQLException {
        var entries = new ArrayList<String>();
        try (var statement = connection.createStatement();
             var rows = statement.executeQuery("SELECT id,author,filename,md5sum FROM databasechangelog ORDER BY orderexecuted")) {
            while (rows.next()) entries.add(rows.getString(1) + ':' + rows.getString(2) + ':'
                    + rows.getString(3) + ':' + rows.getString(4));
        }
        return entries;
    }

    static void addOrganization(Connection connection, int tenant) throws SQLException {
        int person = tenant * 10 + 1;
        execute(connection, "INSERT INTO tenants(id,slug,name,report_zone,status,created_at,updated_at) VALUES ("
                + id(tenant) + ",'org-" + tenant + "','Synthetic organization','UTC','ACTIVE'," + NOW + ',' + NOW + ')');
        execute(connection, "INSERT INTO users(id,email_key,display_name,password_hash,status,created_at,updated_at) VALUES ("
                + id(person) + ",'person-" + tenant + "@example.test','Synthetic account','fixture','ACTIVE'," + NOW + ',' + NOW + ')');
        execute(connection, "INSERT INTO tenant_memberships(id,tenant_id,user_id,status,joined_at,updated_at) VALUES ("
                + id(person) + ',' + id(tenant) + ',' + id(person) + ",'ACTIVE'," + NOW + ',' + NOW + ')');
        execute(connection, "INSERT INTO tenant_ticket_counters(tenant_id,last_number) VALUES (" + id(tenant) + ",1)");
    }

    static void addTicket(Connection connection, int tenant) throws SQLException {
        int prior = tenant * 10;
        execute(connection, "INSERT INTO ticket_categories(id,tenant_id,code,name,created_at,updated_at) VALUES ("
                + id(prior + 2) + ',' + id(tenant) + ",'HELP','Help'," + NOW + ',' + NOW + ')');
        execute(connection, "INSERT INTO tickets(id,tenant_id,number,requester_member_id,category_id,title,description,"
                + "status,cycle_no,version,created_at,updated_at,first_submitted_at) VALUES (" + id(prior + 3)
                + ',' + id(tenant) + ",1," + id(prior + 1) + ',' + id(prior + 2)
                + ",'Synthetic request','Synthetic details','SUBMITTED',1,2," + NOW + ',' + NOW + ',' + NOW + ')');
    }

    private static void addCalendar(Connection connection, int tenant, int calendar) throws SQLException {
        execute(connection, "INSERT INTO business_calendars(id,tenant_id,calendar_key,revision,zone_id,tzdb_version,zone_rules,"
                + "rules_from,rules_until,weekly_intervals,created_at) VALUES (" + id(calendar) + ',' + id(tenant)
                + ",'DEFAULT',1,'UTC','fixed','{}',DATE '2025-12-02',DATE '2031-12-02','{}'," + NOW + ')');
    }

    private static String policy(int tenant, int policy, int calendar, int revision) {
        return "INSERT INTO sla_policies(id,tenant_id,name,priority,revision,calendar_id,response_minutes,resolution_minutes,"
                + "warning_pct,effective_at,created_at) VALUES (" + id(policy) + ',' + id(tenant) + ",'Synthetic SLA','P3',"
                + revision + ',' + id(calendar) + ",60,300,80," + NOW + ',' + NOW + ')';
    }

    private static String cycle(int tenant, int cycle, int ticket, int policy, int number) {
        return "INSERT INTO ticket_sla_cycles(id,tenant_id,ticket_id,policy_id,cycle_no,opened_at,last_resumed_at) VALUES ("
                + id(cycle) + ',' + id(tenant) + ',' + id(ticket) + ',' + id(policy) + ',' + number + ',' + NOW + ',' + NOW + ')';
    }

    private static String milestone(int tenant, int milestone, int cycle) {
        return "INSERT INTO sla_milestones(id,tenant_id,cycle_id,metric,kind,effective_at,recorded_at) VALUES ("
                + id(milestone) + ',' + id(tenant) + ',' + id(cycle) + ",'RESOLUTION','WARNING'," + NOW + ',' + NOW + ')';
    }

    static String outbox(int tenant, int event, int ticket) {
        return "INSERT INTO notification_outbox(id,tenant_id,ticket_id,event_key,event_type,visibility,payload,available_at,"
                + "created_at) VALUES (" + id(event) + ',' + id(tenant) + ',' + id(ticket)
                + ",'synthetic-event','SLA_WARNING','INTERNAL','{}'," + NOW + ',' + NOW + ')';
    }

    static String id(int value) {
        return "X'%032x'".formatted(value);
    }

    static void reject(Connection connection, String sql) {
        var failure = assertThrows(SQLException.class, () -> execute(connection, sql));
        assertThat(failure.getSQLState()).startsWith("23");
    }

    static int count(Connection connection, String sql) throws SQLException {
        try (var statement = connection.createStatement(); var rows = statement.executeQuery(sql)) {
            rows.next();
            return rows.getInt(1);
        }
    }

    static void execute(Connection connection, String sql) throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.executeUpdate(sql);
        }
    }
}
