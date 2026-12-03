package com.casecircuit;

import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;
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

class PhaseThreeMigrationTest {
    private static final String PHASE_TWO = "db/changelog/phase-2.sql";
    private static final String PHASE_THREE = "db/changelog/phase-3.sql";

    @Test
    void upgradePreservesPhaseTwoHistoryAndAppliesOnlySixChanges() throws Exception {
        String url = "jdbc:h2:mem:phase3_upgrade_" + UUID.randomUUID() + ";MODE=MySQL";
        try (var connection = DriverManager.getConnection(url)) {
            update(url, PHASE_TWO);
            insertTenant(connection, 1);
            Map<String, String> oldChanges = phaseTwoChecksums(connection);
            assertThat(oldChanges).hasSize(15);

            update(url, PHASE_THREE);
            update(url, PHASE_THREE);

            assertThat(phaseTwoChecksums(connection)).isEqualTo(oldChanges);
            assertThat(count(connection, "SELECT COUNT(*) FROM databasechangelog")).isEqualTo(21);
            assertThat(count(connection, "SELECT COUNT(*) FROM tenants WHERE id = " + id(1))).isEqualTo(1);
            assertThat(count(connection, "SELECT COUNT(*) FROM permissions")).isEqualTo(36);
        }
    }

    @Test
    void databaseRejectsCrossTenantConnectionsAndSecondOpenAssignment() throws Exception {
        String url = "jdbc:h2:mem:phase3_integrity_" + UUID.randomUUID() + ";MODE=MySQL";
        try (var connection = DriverManager.getConnection(url)) {
            update(url, PHASE_TWO);
            update(url, PHASE_THREE);
            insertTenant(connection, 1);
            insertTenant(connection, 2);
            insertMember(connection, 1, 11);
            insertMember(connection, 1, 12);
            insertMember(connection, 2, 21);
            insertCategory(connection, 1, 101);
            insertCategory(connection, 2, 201);

            var ticketInsert = "INSERT INTO tickets (tenant_id,id,requester_member_id,category_id,title,description,"
                    + "created_at,updated_at) VALUES (";
            reject(connection, ticketInsert + id(1) + ',' + id(1001) + ',' + id(21) + ',' + id(101)
                    + ",'','',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)");
            reject(connection, ticketInsert + id(1) + ',' + id(1001) + ',' + id(11) + ',' + id(201)
                    + ",'','',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)");
            execute(connection, ticketInsert + id(1) + ',' + id(1001) + ',' + id(11) + ',' + id(101)
                    + ",'','',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)");
            reject(connection, "UPDATE tickets SET current_assignee_id=" + id(21) + " WHERE id=" + id(1001));
            reject(connection, "UPDATE tickets SET current_assignee_id=" + id(11) + " WHERE id=" + id(1001));
            reject(connection, "UPDATE tickets SET status='UNKNOWN' WHERE id=" + id(1001));
            reject(connection, "UPDATE tickets SET priority='P5' WHERE id=" + id(1001));
            var submit = "UPDATE tickets SET number=1,status='SUBMITTED',cycle_no=1,first_submitted_at=CURRENT_TIMESTAMP,"
                    + "title='Request',description='Details'";
            reject(connection, submit + ",category_id=NULL WHERE id=" + id(1001));
            execute(connection, submit + " WHERE id=" + id(1001));

            reject(connection, assignment(1, 2001, 1001, 21, 11));
            execute(connection, assignment(1, 2001, 1001, 12, 11));
            reject(connection, assignment(1, 2002, 1001, 12, 11));
            execute(connection, "UPDATE ticket_assignments SET ended_at=started_at WHERE id=" + id(2001));
            execute(connection, assignment(1, 2002, 1001, 12, 11));
            assertThat(count(connection, "SELECT COUNT(*) FROM ticket_assignments WHERE active_slot IS NULL"))
                    .isEqualTo(1);
            assertThat(count(connection, "SELECT COUNT(*) FROM ticket_assignments WHERE active_slot=1"))
                    .isEqualTo(1);

            var comment = "INSERT INTO ticket_comments (tenant_id,id,ticket_id,author_member_id,body,visibility,"
                    + "created_at) VALUES (";
            reject(connection, comment + id(2) + ',' + id(3001) + ',' + id(1001) + ',' + id(21)
                    + ",'Example','PUBLIC',CURRENT_TIMESTAMP)");
            reject(connection, comment + id(1) + ',' + id(3001) + ',' + id(1001) + ',' + id(21)
                    + ",'Example','PUBLIC',CURRENT_TIMESTAMP)");
            reject(connection, comment + id(1) + ',' + id(3001) + ',' + id(1001) + ',' + id(11)
                    + ",'Example','OTHER',CURRENT_TIMESTAMP)");
            execute(connection, comment + id(1) + ',' + id(3001) + ',' + id(1001) + ',' + id(11)
                    + ",'Example','PUBLIC',CURRENT_TIMESTAMP)");
            assertThat(count(connection, "SELECT COUNT(*) FROM ticket_comments")).isEqualTo(1);
        }
    }

    @Test
    void rendersMySqlMigrationWithoutOpeningAJdbcConnection(@TempDir Path temp) throws Exception {
        var history = temp.resolve("mysql-history.csv").toAbsolutePath().toString().replace('\\', '/');
        String offlineUrl = "offline:mysql?version=9.7.2&changeLogFile=" + history;
        var output = new StringWriter();
        try (var resources = new ClassLoaderResourceAccessor();
             var phaseTwo = new Liquibase(PHASE_TWO, resources, new OfflineConnection(offlineUrl, resources))) {
            phaseTwo.changeLogSync(new Contexts(), new LabelExpression(), new StringWriter());
        }
        try (var resources = new ClassLoaderResourceAccessor();
             var migration = new Liquibase(PHASE_THREE, resources, new OfflineConnection(offlineUrl, resources))) {
            migration.validate();
            migration.update(new Contexts(), new LabelExpression(), output);
        }
        String sql = output.toString();
        assertThat(sql).contains("CREATE TABLE tickets", "ENGINE=InnoDB", "uq_ticket_assignments_open",
                        "phase3-ticket-comments")
                .doesNotContain("phase2-", "CREATE DATABASE", "CREATE USER", "DROP TABLE", "ALTER TABLE");
        assertThat(sql.lines().filter(line -> line.startsWith("CREATE TABLE ")).count()).isEqualTo(6);
        Files.writeString(Path.of("target", "phase3-mysql-9.7.2.sql"), sql);
    }

    private static void update(String url, String changelog) throws Exception {
        try (var connection = DriverManager.getConnection(url);
             var resources = new ClassLoaderResourceAccessor();
             var migration = new Liquibase(changelog, resources, new JdbcConnection(connection))) {
            migration.validate();
            migration.update(new Contexts());
        }
    }

    private static Map<String, String> phaseTwoChecksums(Connection connection) throws SQLException {
        var checksums = new LinkedHashMap<String, String>();
        try (var statement = connection.createStatement();
             var history = statement.executeQuery("SELECT id, author, filename, md5sum FROM databasechangelog "
                     + "WHERE id LIKE 'phase2-%' ORDER BY orderexecuted")) {
            while (history.next()) {
                String key = history.getString("id") + ':' + history.getString("author") + ':'
                        + history.getString("filename");
                checksums.put(key, history.getString("md5sum"));
            }
        }
        return checksums;
    }

    private static void insertTenant(Connection connection, int tenant) throws SQLException {
        execute(connection, "INSERT INTO tenants (id,slug,name,report_zone,status,created_at,updated_at) VALUES ("
                + id(tenant) + ",'org-" + tenant + "','Example org','UTC','ACTIVE',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)");
    }

    private static void insertMember(Connection connection, int tenant, int member) throws SQLException {
        execute(connection, "INSERT INTO users (id,email_key,display_name,password_hash,status,created_at,updated_at) "
                + "VALUES (" + id(member) + ",'person-" + member
                + "@example.test','Example member','fixture','ACTIVE',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)");
        execute(connection, "INSERT INTO tenant_memberships (id,tenant_id,user_id,status,joined_at,updated_at) VALUES ("
                + id(member) + ',' + id(tenant) + ',' + id(member) + ",'ACTIVE',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)");
    }

    private static void insertCategory(Connection connection, int tenant, int category) throws SQLException {
        execute(connection, "INSERT INTO ticket_categories (id,tenant_id,code,name,created_at,updated_at) VALUES ("
                + id(category) + ',' + id(tenant) + ",'general','General',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)");
    }

    private static String assignment(int tenant, int assignment, int ticket, int assignee, int actor) {
        return "INSERT INTO ticket_assignments (tenant_id,id,ticket_id,assignee_member_id,actor_member_id,started_at) "
                + "VALUES (" + id(tenant) + ',' + id(assignment) + ',' + id(ticket) + ',' + id(assignee)
                + ',' + id(actor) + ",CURRENT_TIMESTAMP)";
    }

    private static String id(int value) {
        return "X'%032x'".formatted(value);
    }

    private static void reject(Connection connection, String sql) {
        SQLException failure = assertThrows(SQLException.class, () -> execute(connection, sql));
        assertThat(failure.getSQLState()).startsWith("23");
    }

    private static int count(Connection connection, String sql) throws SQLException {
        try (var statement = connection.createStatement(); var result = statement.executeQuery(sql)) {
            result.next();
            return result.getInt(1);
        }
    }

    private static void execute(Connection connection, String sql) throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.executeUpdate(sql);
        }
    }
}
