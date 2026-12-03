package com.casecircuit;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PhaseSevenBackupTest {
    private static final String SCOPED = """
            CREATE TABLE `tenant_memberships` (
              `tenant_id` binary(16) NOT NULL,
              PRIMARY KEY (`tenant_id`),
              CONSTRAINT `fk_tenant` FOREIGN KEY (`tenant_id`) REFERENCES `tenants` (`id`)
            ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs""";

    @Test
    void separatesForeignKeysWithoutDisablingTheirEnforcement() {
        var structure = PhaseSevenBackup.structure("tenant_memberships", SCOPED);
        assertThat(structure.create()).contains("PRIMARY KEY (`tenant_id`)").doesNotContain("FOREIGN KEY", "REFERENCES");
        assertThat(structure.constraints()).containsExactly("ALTER TABLE `tenant_memberships` ADD CONSTRAINT `fk_tenant` "
                + "FOREIGN KEY (`tenant_id`) REFERENCES `tenants` (`id`);");
    }

    @Test
    void rejectsOtherSchemaReferencesAndPotentialExtraStatements() {
        assertThrows(IllegalStateException.class,
                () -> PhaseSevenBackup.structure("tenant_memberships", SCOPED.replace("`tenants`", "`casecircuit_test`.`tenants`")));
        assertThrows(IllegalStateException.class,
                () -> PhaseSevenBackup.structure("tenant_memberships", SCOPED + "; USE `casecircuit_test`"));
        assertThrows(IllegalStateException.class,
                () -> PhaseSevenBackup.structure("tenant_memberships", SCOPED.replace("`tenants`", "`unrelated_table`")));
    }
}
