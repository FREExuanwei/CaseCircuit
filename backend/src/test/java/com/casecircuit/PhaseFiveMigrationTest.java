package com.casecircuit;

import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.List;

import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.OfflineConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static com.casecircuit.PhaseFourMigrationTest.*;
import static org.assertj.core.api.Assertions.assertThat;

class PhaseFiveMigrationTest {
    private static final List<String> PRIOR = List.of("db/changelog/phase-2.sql", "db/changelog/phase-3.sql",
            "db/changelog/phase-4.sql");
    private static final String MASTER = "db/changelog/db.changelog-master.yaml";

    @Test
    void upgradesAnExistingSchemaWithoutChangingHistoryOrOriginalEvents() throws Exception {
        var url = databaseUrl();
        try (var db = DriverManager.getConnection(url)) {
            for (var changelog : PRIOR) update(url, changelog);
            addOrganization(db, 1);
            addTicket(db, 1);
            execute(db, outbox(1, 15, 13));
            var prior = history(db);
            assertThat(prior).hasSize(27);
            update(url, MASTER);
            var upgraded = history(db);
            update(url, MASTER);
            assertThat(upgraded).hasSize(29).startsWith(prior.toArray(String[]::new));
            assertThat(history(db)).isEqualTo(upgraded);
            assertThat(count(db, "SELECT COUNT(*) FROM tickets WHERE id=" + id(13))).isEqualTo(1);
            assertThat(count(db, "SELECT COUNT(*) FROM notification_outbox WHERE id=" + id(15) + " AND status='PENDING'"))
                    .isEqualTo(1);
        }
    }

    @Test
    void freshChainRejectsCrossTenantAndDuplicateAssociations() throws Exception {
        var url = databaseUrl();
        try (var db = DriverManager.getConnection(url)) {
            update(url, MASTER);
            assertThat(history(db)).hasSize(29);
            for (int tenant : new int[]{1, 2}) {
                addOrganization(db, tenant);
                addTicket(db, tenant);
                execute(db, outbox(tenant, tenant * 10 + 5, tenant * 10 + 3));
            }
            reject(db, notification(1, 16, 25, 11));
            reject(db, notification(1, 16, 15, 21));
            execute(db, notification(1, 16, 15, 11));
            reject(db, notification(1, 17, 15, 11));
            reject(db, attachment(1, 18, 23, 11, "QUARANTINED"));
            reject(db, attachment(1, 18, 13, 21, "QUARANTINED"));
            reject(db, attachment(1, 18, 13, 11, "AVAILABLE"));
            execute(db, attachment(1, 18, 13, 11, "QUARANTINED"));
            assertThat(count(db, "SELECT COUNT(*) FROM ticket_attachments")).isEqualTo(1);
        }
    }

    @Test
    void generatesOnlyStageFiveBusinessDdlForOfflineMySql(@TempDir Path temp) throws Exception {
        String csv = temp.resolve("phase5-history.csv").toAbsolutePath().toString().replace('\\', '/');
        String url = "offline:mysql?version=9.7.2&changeLogFile=" + csv;
        try (var resources = new ClassLoaderResourceAccessor()) {
            for (var changelog : PRIOR) {
                try (var migration = new Liquibase(changelog, resources, new OfflineConnection(url, resources))) {
                    migration.changeLogSync(new Contexts(), new LabelExpression(), new StringWriter());
                }
            }
            var output = new StringWriter();
            try (var migration = new Liquibase(MASTER, resources, new OfflineConnection(url, resources))) {
                migration.validate();
                migration.update(new Contexts(), new LabelExpression(), output);
            }
            var sql = output.toString();
            assertThat(sql.lines().filter(line -> line.startsWith("CREATE TABLE ")).count()).isEqualTo(2);
            assertThat(sql).contains("CREATE TABLE notifications", "CREATE TABLE ticket_attachments", "ENGINE=InnoDB")
                    .doesNotContain("phase2-", "phase3-", "phase4-", "CREATE DATABASE", "CREATE USER", "DROP TABLE");
            Files.writeString(Path.of("target", "phase5-mysql-9.7.2.sql"), sql);
        }
    }

    private static String notification(int tenant, int notification, int event, int member) {
        return "INSERT INTO notifications(id,tenant_id,outbox_id,recipient_member_id,type,created_at) VALUES ("
                + id(notification) + ',' + id(tenant) + ',' + id(event) + ',' + id(member) + ",'SLA_WARNING'," + NOW + ')';
    }

    private static String attachment(int tenant, int attachment, int ticket, int member, String status) {
        return "INSERT INTO ticket_attachments(id,tenant_id,ticket_id,uploaded_by,storage_key,display_name,content_type,"
                + "byte_size,visibility,status,created_at) VALUES (" + id(attachment) + ',' + id(tenant) + ',' + id(ticket)
                + ',' + id(member) + ",'3976e29a-c08a-429f-a224-a71fcf839150','synthetic.txt','text/plain',10,'PUBLIC','"
                + status + "'," + NOW + ')';
    }
}
