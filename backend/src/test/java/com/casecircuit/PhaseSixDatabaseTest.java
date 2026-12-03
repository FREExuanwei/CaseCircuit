package com.casecircuit;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PhaseSixDatabaseTest {
    @Test
    void offlineReviewIncludesOnlyTheFourteenApprovedTableAdditions() throws Exception {
        var sql = PhaseSixDatabase.reviewedSql();
        assertThat(sql.lines().filter(line -> line.startsWith("CREATE TABLE ")).count()).isEqualTo(14);
        assertThat(sql).contains("CREATE TABLE tickets (", "CREATE TABLE ticket_sla_cycles (", "CREATE TABLE ticket_attachments (")
                .doesNotContain("phase2-", "ALTER TABLE", "DROP TABLE", "TRUNCATE", "CREATE USER", "CREATE DATABASE");
    }

    @Test
    void runtimeGrantPlanHasOnlyScopedDmlOnTheChangedTables() {
        var sql = PhaseSixDatabase.grantSql();
        assertThat(sql.lines()).hasSize(15).allMatch(line -> line.matches(
                "GRANT SELECT, (?:INSERT(?:, UPDATE)?|UPDATE) ON `casecircuit_test`\\.`[a-z_]+` TO "
                        + "'casecircuit_test_runtime'@'127\\.0\\.0\\.1';"));
        assertThat(sql).contains("GRANT SELECT, UPDATE ON `casecircuit_test`.`tenant_ticket_counters`",
                "GRANT SELECT, INSERT, UPDATE ON `casecircuit_test`.`notification_outbox`")
                .doesNotContain("databasechangelog", "WITH GRANT OPTION", "*.*");
    }
}
