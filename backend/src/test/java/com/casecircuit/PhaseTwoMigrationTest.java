package com.casecircuit;

import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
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

class PhaseTwoMigrationTest {
    private static final String CHANGELOG = "db/changelog/phase-2.sql";
    private static final int CHANGES = 15;

    @Test
    void mySqlSqlCanBeRenderedWithoutOpeningAJdbcConnection(@TempDir Path temp) throws Exception {
        var history = temp.resolve("mysql-history.csv").toAbsolutePath().toString().replace('\\', '/');
        var output = new StringWriter();
        try (var resources = new ClassLoaderResourceAccessor();
             var migration = new Liquibase(CHANGELOG, resources,
                     new OfflineConnection("offline:mysql?version=9.7.2&changeLogFile=" + history, resources))) {
            migration.validate();
            migration.update(new Contexts(), new LabelExpression(), output);
        }
        assertThat(output.toString()).contains("CREATE TABLE users", "ENGINE=InnoDB",
                "FOREIGN KEY (id,owner_member_id) REFERENCES tenant_memberships(tenant_id,id)",
                "FOREIGN KEY (tenant_id,membership_id) REFERENCES tenant_memberships(tenant_id,id)",
                "phase2-permission-codes").doesNotContain("CREATE DATABASE", "CREATE USER");
        Files.writeString(Path.of("target", "phase2-mysql-9.7.2.sql"), output.toString());
    }

    @Test
    void h2ReapplyingRollbackAndRebuildingPreservesChangelogSemantics() throws Exception {
        String url = "jdbc:h2:mem:phase2_rollback_" + UUID.randomUUID() + ";MODE=MySQL";
        try (var connection = DriverManager.getConnection(url);
             var resources = new ClassLoaderResourceAccessor();
             var migration = new Liquibase(CHANGELOG, resources, new JdbcConnection(connection))) {
            migration.update(new Contexts());
            migration.validate();
            migration.update(new Contexts());
            try (var statement = connection.createStatement();
                 var history = statement.executeQuery("SELECT COUNT(*) FROM DATABASECHANGELOG")) {
                assertThat(history.next()).isTrue();
                assertThat(history.getInt(1)).isEqualTo(CHANGES);
            }
            migration.rollback(CHANGES, new Contexts(), new LabelExpression());
            try (var statement = connection.createStatement();
                 var table = statement.executeQuery("SELECT COUNT(*) FROM information_schema.tables "
                         + "WHERE table_schema='PUBLIC' AND table_name='USERS'")) {
                assertThat(table.next()).isTrue();
                assertThat(table.getInt(1)).isZero();
            }
            migration.update(new Contexts());
            try (var statement = connection.createStatement();
                 var catalog = statement.executeQuery("SELECT COUNT(*) FROM permissions")) {
                assertThat(catalog.next()).isTrue();
                assertThat(catalog.getInt(1)).isEqualTo(36);
            }
        }
    }
}
