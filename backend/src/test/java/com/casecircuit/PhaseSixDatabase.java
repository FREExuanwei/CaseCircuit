package com.casecircuit;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;

import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Explicitly invoked local acceptance runner. Ordinary Maven tests never open MySQL. */
public final class PhaseSixDatabase {
    private static final String DATABASE = "casecircuit_test";
    private static final String MIGRATOR = DATABASE + "_migrator";
    private static final String RUNTIME = DATABASE + "_runtime";
    private static final String JDBC = "jdbc:mysql://127.0.0.1:3306/casecircuit_test"
            + "?sslMode=REQUIRED&connectTimeout=5000&socketTimeout=20000&connectionTimeZone=UTC&allowMultiQueries=false";
    private static final String COLLATION = "utf8mb4_0900_as_cs";
    private static final String MASTER = "db/changelog/db.changelog-master.yaml";
    private static final String PREFIX = "db/changelog/";
    private static final String ORIGINAL_RUN = "verified-phase2-source";
    private static final int BASELINE = 15;
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Set<String> LEGACY_TABLES = Set.of("users", "tenants", "tenant_memberships", "tenant_invitations",
            "roles", "permissions", "role_permissions", "membership_roles", "tenant_ticket_counters", "idempotency_records",
            "audit_logs", "platform_governance", "databasechangelog", "databasechangeloglock");
    private static final Map<String, String> APPROVED_SOURCES = Map.of(
            "phase-2.sql", "9a47b3673236b7f0fc78c5d0556dfbf08238873359394d578617b48d313c7824",
            "phase-3.sql", "eae6048676326c47cb20e33e3569f6b83eb81b8ab0fe17b3e7b7adbef684d293",
            "phase-4.sql", "5fc7cca56bf899a883f4f8b5aab3acb978a17488e9f8b4e8a167ce6d46b2f7e0",
            "phase-5-notification.sql", "2a5ba96a9aa83f4bab4b7281a1e54146769de0f97494f5c98e368e97a17b6cb4",
            "phase-5-attachments.sql", "da13f859de74b6d95f2d685b06a6921c11269038bed89bb59847bcddd328ed1a");
    private static final List<String> SOURCE_ORDER = List.of("phase-2.sql", "phase-3.sql", "phase-4.sql",
            "phase-5-notification.sql", "phase-5-attachments.sql");
    private static final String READ_APPEND = "SELECT, INSERT";
    private static final String READ_WRITE = "SELECT, INSERT, UPDATE";
    private static final Map<String, String> DELTA = Map.ofEntries(
            Map.entry("tenant_ticket_counters", "SELECT, UPDATE"),
            Map.entry("ticket_categories", READ_WRITE), Map.entry("tickets", READ_WRITE),
            Map.entry("ticket_assignments", READ_WRITE), Map.entry("ticket_status_histories", READ_APPEND),
            Map.entry("ticket_triage_histories", READ_APPEND), Map.entry("ticket_comments", READ_APPEND),
            Map.entry("business_calendars", READ_APPEND), Map.entry("business_calendar_exceptions", READ_APPEND),
            Map.entry("sla_policies", READ_WRITE), Map.entry("ticket_sla_cycles", READ_WRITE),
            Map.entry("sla_milestones", READ_APPEND), Map.entry("notification_outbox", READ_WRITE),
            Map.entry("notifications", READ_WRITE), Map.entry("ticket_attachments", READ_WRITE));
    private static final Pattern DEFINITION = Pattern.compile("(?m)^--changeset casecircuit:([a-z0-9-]+)\\n"
            + "(CREATE TABLE ([a-z_]+) \\(\\n[^;]+\\) ENGINE=InnoDB);\\n--rollback DROP TABLE \\3;[ \\t]*$");
    private static final Pattern CONSTRAINT = Pattern.compile("CONSTRAINT ([a-z_]+) (FOREIGN KEY|UNIQUE|CHECK)");
    private static final Pattern FOREIGN_KEY = Pattern.compile("CONSTRAINT ([a-z_]+) FOREIGN KEY \\(([^)]+)\\)"
            + " REFERENCES ([a-z_]+)\\(([^)]+)\\)");
    private static final Pattern INDEX = Pattern.compile("(?m)^\\s*INDEX ([a-z_]+) \\(([^)]+)\\)");
    private static final Pattern TIMESTAMP = Pattern.compile("(?m)^\\s+([a-z_]+) DATETIME\\(6\\)");

    private record Definition(String id, String file, String table, String sql) {}
    private record Provenance(JsonNode history, JsonNode migratorGrants, JsonNode runtimeGrants, String originalDdlHash) {}

    private final Path run;
    private final Provenance original;
    private final List<Definition> plan;
    private String stage = "initialization";

    private PhaseSixDatabase(Path run, Provenance original, List<Definition> plan) {
        this.run = run;
        this.original = original;
        this.plan = plan;
    }

    public static void main(String[] args) {
        PhaseSixDatabase runner = null;
        try {
            require(args.length == 2 && Set.of("preflight", "migrate", "verify-runtime").contains(args[0]),
                    "Expected preflight, migrate, or verify-runtime and a project evidence directory.");
            Path root = projectRoot();
            Path run = Path.of(args[1]).toAbsolutePath().normalize();
            require(run.startsWith(root.resolve(".integration")) && !run.equals(root.resolve(".integration"))
                    && Files.isDirectory(run, LinkOption.NOFOLLOW_LINKS) && run.equals(run.toRealPath()),
                    "The evidence directory must already exist within the project integration directory.");
            Path receipt = root.resolve(".integration/mysql-9.7.2").resolve(ORIGINAL_RUN);
            require(!run.startsWith(receipt), "The historical receipt is read-only.");
            runner = new PhaseSixDatabase(run, provenance(receipt), definitions());
            JsonNode settings = JSON.readTree(System.in);
            require(settings != null && settings.isObject(), "Use the verified local stdin authentication channel.");
            switch (args[0]) {
                case "preflight" -> runner.preflight(settings);
                case "migrate" -> runner.migrate(settings);
                case "verify-runtime" -> runner.verifyRuntime(settings);
                default -> throw new IllegalStateException("Invalid action");
            }
            System.out.println("PASS " + args[0]);
        } catch (Exception failure) {
            System.err.println("STOP " + (runner == null ? "initialization" : runner.stage)
                    + " [" + failure.getClass().getSimpleName() + "]");
            if (failure instanceof GateException gate) System.err.println("STOP detail " + gate.getMessage());
            for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
                if (cause instanceof SQLException sql) {
                    System.err.printf("SQLState=%s vendorCode=%d%n", sql.getSQLState(), sql.getErrorCode());
                    break;
                }
            }
            System.exit(1);
        }
    }

    private void preflight(JsonNode settings) throws Exception {
        stage = "verify original target with both dedicated accounts";
        try (var migrator = open(MIGRATOR, password(settings, "migrator"));
             var runtime = open(RUNTIME, password(settings, "runtime"))) {
            checkGrants(migrator, original.migratorGrants(), 2);
            checkGrants(runtime, original.runtimeGrants(), LEGACY_TABLES.size() - 1);
            historyDenied(runtime);
            Map<String, Object> initial = baseline(migrator);
            write("phase6-reviewed-incremental.sql", reviewedSql(plan));
            write("phase6-runtime-grants.sql", grantSql());
            evidence("preflight.json", Map.of("at", Instant.now(), "migrator", endpoint(migrator),
                    "runtime", endpoint(runtime), "sameOriginalGrants", true, "runtimeHistoryDenied", true,
                    "expectedAdditiveStatements", plan.size(), "proposedRuntimeGrantStatements", DELTA.size(), "baseline", initial));
        }
    }

    private void migrate(JsonNode settings) throws Exception {
        stage = "revalidate preflight evidence before migration";
        var preflight = read(run.resolve("preflight.json"));
        require(preflight.path("sameOriginalGrants").asBoolean(false)
                && Files.readString(run.resolve("phase6-reviewed-incremental.sql")).equals(reviewedSql(plan))
                && Files.readString(run.resolve("phase6-runtime-grants.sql")).equals(grantSql()),
                "The reviewed migration or grant plan differs from preflight.");
        try (var db = open(MIGRATOR, password(settings, "migrator"));
             var resources = new ClassLoaderResourceAccessor();
             var liquibase = new Liquibase(MASTER, resources, new JdbcConnection(db))) {
            checkGrants(db, original.migratorGrants(), 2);
            var before = baseline(db);
            require(JSON.valueToTree(before).equals(preflight.path("baseline")), "Live schema or data changed since preflight.");
            configureHistoryNames(db, liquibase);
            liquibase.validate();
            require(liquibase.listUnrunChangeSets(new Contexts(), new LabelExpression()).stream()
                    .map(change -> change.getId()).toList().equals(plan.stream().map(Definition::id).toList()),
                    "Liquibase pending changesets disagree with the reviewed order.");
            evidence("migration-attempt.json", Map.of("at", Instant.now(), "database", DATABASE,
                    "historyBefore", BASELINE, "historyExpected", 29, "automaticRetry", false));

            var transitions = new LinkedHashMap<String, Integer>();
            transitions.put("before", BASELINE);
            var contexts = new Contexts();
            var labels = new LabelExpression();
            for (int total : List.of(21, 27, 29)) {
                stage = "apply reviewed changes through " + total;
                int applied = transitions.lastEntry().getValue();
                liquibase.update(total - applied, contexts, labels);
                validateApplied(db, total);
                require(oldData(db).equals(before.get("businessData")), "Original business table data changed during migration.");
                require(legacyDdlHash(db).equals(original.originalDdlHash()), "An original table definition changed.");
                transitions.put("after" + total, total);
                evidence("migration-applied-" + total + ".json", Map.of("at", Instant.now(), "historyCount", total,
                        "originalDataPreserved", true, "originalDdlPreserved", true));
            }

            stage = "validate installed schema and prove safe no-op";
            liquibase.validate();
            require(liquibase.listUnrunChangeSets(contexts, labels).isEmpty(), "Pending changes remain after the verified migration.");
            var first = history(db);
            liquibase.update(contexts, labels);
            require(first.equals(history(db)), "The no-op rerun modified the change history.");
            validateApplied(db, 29);
            require(oldData(db).equals(before.get("businessData")), "Original business table data changed after migration.");
            evidence("migration.json", Map.of("at", Instant.now(), "endpoint", endpoint(db), "changesetCounts", transitions,
                    "noOpRerun", true, "liquibaseValidate", true, "history", first, "tableCount", 28,
                    "originalDataPreserved", true, "originalDdlPreserved", true, "businessData", before.get("businessData")));
        }
    }

    private void verifyRuntime(JsonNode settings) throws Exception {
        stage = "verify final schema and runtime privileges";
        var migration = read(run.resolve("migration.json"));
        require(migration.path("noOpRerun").asBoolean(false), "Verified migration receipt is missing.");
        try (var db = open(MIGRATOR, password(settings, "migrator")); var runtime = open(RUNTIME, password(settings, "runtime"))) {
            checkGrants(db, original.migratorGrants(), 2);
            validateApplied(db, 29);
            require(JSON.valueToTree(history(db)).equals(migration.path("history")), "Live history differs from the migration receipt.");
            require(JSON.valueToTree(oldData(db)).equals(migration.path("businessData")),
                    "Original data diverged before runtime verification. Verify grants before running fixtures.");
            var grants = runtimePermissions(runtime);
            require(grants.equals(expectedRuntime()), "Runtime effective table privileges differ from the least-privilege plan.");
            historyDenied(runtime);
            for (var table : grants.keySet()) {
                if (!grants.get(table).contains("SELECT")) continue;
                rows(runtime, "SELECT 1 FROM " + identifier(table) + " LIMIT 1");
            }
            evidence("runtime-verification.json", Map.of("at", Instant.now(), "runtime", endpoint(runtime),
                    "migrator", endpoint(db), "tablePrivileges", grants, "runtimeHistoryDenied", true,
                    "unchangedMigratorGrant", true, "noAdditionalGrants", true));
        }
    }

    private Map<String, Object> baseline(Connection db) throws Exception {
        var expected = tables(db);
        require(expected.equals(new TreeSet<>(LEGACY_TABLES)), "The pre-migration table inventory differs from the original baseline.");
        require(JSON.valueToTree(history(db)).equals(original.history()), "Original Liquibase IDs, paths, order or checksums differ.");
        require(legacyDdlHash(db).equals(original.originalDdlHash()), "The original table definitions differ from the recorded schema.");
        schemaProperties(db);
        require(value(db, "SELECT COUNT(*) FROM permissions").equals("36"), "The original permission catalog count differs.");
        require(value(db, "SELECT COUNT(*) FROM databasechangeloglock WHERE LOCKED=0").equals("1"),
                "The migration lock is held or does not match its original form.");
        return Map.of("tables", expected, "history", history(db), "originalDdlHash", original.originalDdlHash(), "businessData", oldData(db));
    }

    private void validateApplied(Connection db, int count) throws Exception {
        var entries = history(db);
        require(entries.size() == count && JSON.valueToTree(entries.subList(0, BASELINE)).equals(original.history()),
                "The migration history count or original prefix differs.");
        Set<String> expectedTables = new TreeSet<>(LEGACY_TABLES);
        for (int i = 0; i < count - BASELINE; i++) {
            var change = plan.get(i);
            var entry = entries.get(BASELINE + i);
            require(entry.get(0).equals(change.id()) && entry.get(1).equals("casecircuit")
                    && entry.get(2).equals(change.file()) && entry.get(3).matches("9:[0-9a-f]{32}"),
                    "An incremental changeset ID, author, path or checksum differs.");
            expectedTables.add(change.table());
            checkDefinition(db, change);
        }
        require(tables(db).equals(expectedTables), "Unexpected table inventory after migration.");
        schemaProperties(db);
    }

    private static void checkDefinition(Connection db, Definition change) throws Exception {
        String table = " AND TABLE_NAME='" + change.table() + "'";
        var expected = CONSTRAINT.matcher(change.sql());
        var actual = new TreeMap<String, String>();
        for (var row : rows(db, "SELECT CONSTRAINT_NAME,CONSTRAINT_TYPE FROM INFORMATION_SCHEMA.TABLE_CONSTRAINTS"
                + " WHERE TABLE_SCHEMA='casecircuit_test'" + table)) actual.put(row.get(0), row.get(1));
        while (expected.find()) require(expected.group(2).equals(actual.get(expected.group(1))),
                "An expected database constraint is missing on " + change.table() + '.');
        var ref = FOREIGN_KEY.matcher(change.sql());
        while (ref.find()) {
            var keys = rows(db, "SELECT COLUMN_NAME,REFERENCED_TABLE_SCHEMA,REFERENCED_TABLE_NAME,REFERENCED_COLUMN_NAME"
                    + " FROM INFORMATION_SCHEMA.KEY_COLUMN_USAGE WHERE TABLE_SCHEMA='casecircuit_test'" + table
                    + " AND CONSTRAINT_NAME='" + ref.group(1) + "' ORDER BY ORDINAL_POSITION");
            var localColumns = List.of(ref.group(2).split(",\\s*"));
            var foreignColumns = List.of(ref.group(4).split(",\\s*"));
            require(keys.size() == localColumns.size(), "Foreign key arity differs on " + change.table() + '.');
            for (int i = 0; i < keys.size(); i++) require(keys.get(i).equals(List.of(localColumns.get(i), DATABASE,
                    ref.group(3), foreignColumns.get(i))), "Foreign key target differs on " + change.table() + '.');
        }
        var indexes = INDEX.matcher(change.sql());
        while (indexes.find()) {
            var columns = column(db, "SELECT COLUMN_NAME FROM INFORMATION_SCHEMA.STATISTICS WHERE TABLE_SCHEMA='casecircuit_test'"
                    + table + " AND INDEX_NAME='" + indexes.group(1) + "' ORDER BY SEQ_IN_INDEX");
            require(columns.equals(List.of(indexes.group(2).split(",\\s*"))), "Index columns differ on " + change.table() + '.');
        }
        var time = TIMESTAMP.matcher(change.sql());
        while (time.find()) require(rows(db, "SELECT DATA_TYPE,DATETIME_PRECISION FROM INFORMATION_SCHEMA.COLUMNS"
                + " WHERE TABLE_SCHEMA='casecircuit_test'" + table + " AND COLUMN_NAME='" + time.group(1) + "'")
                .equals(List.of(List.of("datetime", "6"))), "Timestamp precision differs on " + change.table() + '.');
        if (change.sql().contains("GENERATED ALWAYS")) {
            var type = rows(db, "SELECT DATA_TYPE,EXTRA FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA='casecircuit_test'"
                    + table + " AND COLUMN_NAME IN ('active_slot','open_slot')");
            require(type.equals(List.of(List.of("tinyint", "VIRTUAL GENERATED"))), "Generated slot differs on " + change.table() + '.');
        }
    }

    private static void schemaProperties(Connection db) throws Exception {
        require(rows(db, "SELECT DEFAULT_CHARACTER_SET_NAME,DEFAULT_COLLATION_NAME FROM INFORMATION_SCHEMA.SCHEMATA"
                + " WHERE SCHEMA_NAME='casecircuit_test'").equals(List.of(List.of("utf8mb4", COLLATION))),
                "The schema charset or collation differs.");
        require(value(db, "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA='casecircuit_test'"
                + " AND (TABLE_TYPE<>'BASE TABLE' OR ENGINE<>'InnoDB' OR TABLE_COLLATION<>'" + COLLATION + "')").equals("0"),
                "A table type, engine or collation differs.");
        require(value(db, "SELECT COUNT(*) FROM INFORMATION_SCHEMA.KEY_COLUMN_USAGE WHERE TABLE_SCHEMA='casecircuit_test'"
                + " AND REFERENCED_TABLE_SCHEMA IS NOT NULL AND REFERENCED_TABLE_SCHEMA<>'casecircuit_test'").equals("0"),
                "The test schema references a different schema.");
    }

    private static Map<String, Map<String, Object>> oldData(Connection db) throws Exception {
        var snapshot = new TreeMap<String, Map<String, Object>>();
        for (String table : new TreeSet<>(LEGACY_TABLES)) {
            if (table.startsWith("databasechangelog")) continue;
            long count = Long.parseLong(value(db, "SELECT COUNT(*) FROM " + identifier(table)));
            require(count <= 50_000, "A historical table has outgrown the bounded fingerprint check.");
            var select = column(db, "SELECT COLUMN_NAME FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA='casecircuit_test'"
                    + " AND TABLE_NAME='" + table + "' ORDER BY ORDINAL_POSITION").stream()
                    .map(name -> "COALESCE(HEX(CAST(" + identifier(name) + " AS BINARY)),'-')").toList();
            require(!select.isEmpty(), "A historical table has no visible columns.");
            var digest = MessageDigest.getInstance("SHA-256");
            var hashes = column(db, "SELECT SHA2(CONCAT_WS(':'," + String.join(",", select) + "),256) FROM " + identifier(table)
                    + " ORDER BY 1 LIMIT 50001");
            require(hashes.size() == count, "A historical table changed during its fingerprint check.");
            for (String hash : hashes) {
                require(hash != null && hash.matches("[a-fA-F0-9]{64}"), "Unexpected historical row hash.");
                digest.update(HexFormat.of().parseHex(hash));
            }
            snapshot.put(table, Map.of("rows", Math.toIntExact(count), "sha256", HexFormat.of().formatHex(digest.digest())));
        }
        return snapshot;
    }

    private static String legacyDdlHash(Connection db) throws Exception {
        var definitions = new TreeMap<String, String>();
        for (String table : LEGACY_TABLES) definitions.put(table,
                rows(db, "SHOW CREATE TABLE " + identifier(table)).getFirst().get(1).replace("\r\n", "\n").strip());
        return sha(JSON.writeValueAsBytes(definitions));
    }

    private Map<String, Set<String>> expectedRuntime() {
        var expected = new TreeMap<String, Set<String>>();
        for (JsonNode line : original.runtimeGrants()) {
            if (!line.asText().startsWith("GRANT USAGE ")) addRuntimeGrant(expected, line.asText());
        }
        DELTA.forEach((table, rights) -> expected.computeIfAbsent(table, ignored -> new TreeSet<>())
                .addAll(List.of(rights.split(", "))));
        return expected;
    }

    private static Map<String, Set<String>> runtimePermissions(Connection db) throws Exception {
        checkNoEffectiveRoles(db);
        var grants = new TreeMap<String, Set<String>>();
        var lines = column(db, "SHOW GRANTS");
        require(lines.stream().filter(line -> line.equals("GRANT USAGE ON *.* TO `" + RUNTIME + "`@`127.0.0.1`")).count() == 1,
                "The runtime global USAGE entry differs.");
        for (String line : lines) {
            if (!line.startsWith("GRANT USAGE ")) addRuntimeGrant(grants, line);
        }
        return grants;
    }

    private static void addRuntimeGrant(Map<String, Set<String>> grants, String line) {
        var match = Pattern.compile("GRANT ([A-Z, ]+) ON `casecircuit_test`\\.`([a-z_]+)` TO `"
                + RUNTIME + "`@`127\\.0\\.0\\.1`").matcher(line);
        require(match.matches(), "Runtime has an unexpected global, schema, role or grant-option privilege.");
        var privileges = new TreeSet<>(List.of(match.group(1).split(", ")));
        require(Set.of("SELECT", "INSERT", "UPDATE", "DELETE").containsAll(privileges)
                && grants.putIfAbsent(match.group(2), privileges) == null, "Unexpected or duplicate runtime privileges.");
    }

    private static void checkGrants(Connection db, JsonNode receipt, int size) throws Exception {
        checkNoEffectiveRoles(db);
        var recorded = new TreeSet<String>();
        receipt.forEach(row -> recorded.add(row.asText()));
        var current = new TreeSet<>(column(db, "SHOW GRANTS"));
        require(recorded.size() == size && current.equals(recorded), "The dedicated account grants differ from the original receipt.");
    }

    private static void checkNoEffectiveRoles(Connection db) throws Exception {
        require(value(db, "SELECT CURRENT_ROLE()").equals("NONE")
                && value(db, "SELECT COALESCE(@@GLOBAL.mandatory_roles, '')=''").equals("1"),
                "The dedicated account has additional effective roles.");
    }

    private static void historyDenied(Connection db) throws Exception {
        for (String table : List.of("databasechangelog", "databasechangeloglock")) {
            try {
                rows(db, "SELECT 1 FROM " + identifier(table) + " LIMIT 1");
                throw new GateException("The runtime account can read Liquibase metadata.");
            } catch (SQLException denied) {
                require(denied.getErrorCode() == 1142, "The runtime privilege check failed for an unexpected reason.");
            }
        }
    }

    private static Connection open(String user, String password) throws Exception {
        var properties = new Properties();
        properties.setProperty("user", user);
        properties.setProperty("password", password);
        var db = DriverManager.getConnection(JDBC, properties);
        try {
            endpoint(db);
            require(value(db, "SELECT CURRENT_USER()").equals(user + "@127.0.0.1"), "Unexpected dedicated account identity.");
            require(value(db, "SELECT @@SESSION.foreign_key_checks").equals("1"), "Foreign keys are not enforced in this session.");
            try (var statement = db.createStatement()) { statement.execute("SET SESSION time_zone='+00:00'"); }
            db.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);
            require(rows(db, "SELECT @@SESSION.time_zone,@@SESSION.transaction_isolation")
                    .equals(List.of(List.of("+00:00", "READ-COMMITTED"))), "UTC or READ COMMITTED session verification failed.");
            return db;
        } catch (Exception failure) {
            db.close();
            throw failure;
        }
    }

    private static Map<String, Object> endpoint(Connection db) throws Exception {
        String version = value(db, "SELECT VERSION()");
        var tls = rows(db, "SHOW SESSION STATUS LIKE 'Ssl_cipher'");
        require(value(db, "SELECT DATABASE()").equals(DATABASE) && value(db, "SELECT @@port").equals("3306")
                && version.matches("9\\.7\\.2(?:[-+][A-Za-z0-9._-]+)?") && tls.size() == 1 && !tls.getFirst().get(1).isBlank()
                && db.getMetaData().getDriverVersion().contains("26.10.0"), "The target schema, port, version, driver or TLS differs.");
        return Map.of("database", DATABASE, "host", "127.0.0.1", "port", 3306, "version", version,
                "tlsCipher", tls.getFirst().get(1), "driver", "26.10.0");
    }

    private static void configureHistoryNames(Connection db, Liquibase liquibase) throws Exception {
        for (String physical : column(db, "SELECT TABLE_NAME FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA='casecircuit_test'"
                + " AND LOWER(TABLE_NAME) IN ('databasechangelog','databasechangeloglock')")) {
            if (physical.equalsIgnoreCase("databasechangelog")) liquibase.getDatabase().setDatabaseChangeLogTableName(physical);
            else liquibase.getDatabase().setDatabaseChangeLogLockTableName(physical);
        }
    }

    private static Provenance provenance(Path receipt) throws Exception {
        require(Files.isDirectory(receipt, LinkOption.NOFOLLOW_LINKS) && receipt.equals(receipt.toRealPath()),
                "Original database creation evidence is not in its expected location.");
        var pre = read(receipt.resolve("preflight.json"));
        var creation = read(receipt.resolve("creation.json"));
        var migration = read(receipt.resolve("migration.json"));
        var runtime = read(receipt.resolve("runtime-verified.json"));
        var snapshot = read(receipt.resolve("backup-source-20261201.json"));
        var provisioning = read(receipt.resolve("provision.json"));
        require(List.of(pre, creation, migration, runtime, snapshot, provisioning).stream()
                .allMatch(entry -> entry.path("run").asText().equals(ORIGINAL_RUN))
                && creation.path("database").asText().equals(DATABASE) && !pre.path("schemaExisted").asBoolean(true)
                && !pre.path("accountNamesExisted").asBoolean(true)
                && creation.path("preflightSha256").asText().equals(sha(Files.readAllBytes(receipt.resolve("preflight.json"))))
                && migration.path("changesets").size() == BASELINE && snapshot.path("ddlSha256").asText().matches("[a-f0-9]{64}")
                && provisioning.path("bothDedicatedAccountsCreated").asBoolean(false), "Original creation and migration receipts differ.");
        return new Provenance(migration.path("changesets"), provisioning.path("migrationGrant"), runtime.path("grants"),
                snapshot.path("ddlSha256").asText());
    }

    private static List<Definition> definitions() throws Exception {
        String master = resource(MASTER).replace("\r\n", "\n").strip();
        String expected = "databaseChangeLog:" + String.join("", SOURCE_ORDER.stream()
                .map(file -> "\n  - include:\n      file: " + PREFIX + file).toList());
        require(master.equals(expected), "The master changelog has an unexpected include or order.");
        var statements = new ArrayList<Definition>();
        for (String file : SOURCE_ORDER) {
            byte[] content = resourceBytes(PREFIX + file);
            require(sha(content).equals(APPROVED_SOURCES.get(file)), "Approved changelog bytes differ for " + file + '.');
            if (file.equals("phase-2.sql")) continue;
            String body = new String(content, StandardCharsets.UTF_8).replace("\r\n", "\n");
            var matcher = DEFINITION.matcher(body);
            int count = 0;
            while (matcher.find()) {
                statements.add(new Definition(matcher.group(1), PREFIX + file, matcher.group(3), matcher.group(2)));
                count++;
            }
            require(count == (file.startsWith("phase-5") ? 1 : 6), "The reviewed file is not exclusively the expected table additions.");
        }
        require(statements.stream().map(Definition::table).collect(java.util.stream.Collectors.toSet())
                .equals(DELTA.keySet().stream().filter(table -> !table.equals("tenant_ticket_counters"))
                        .collect(java.util.stream.Collectors.toSet())), "New table additions do not match the approved grant plan.");
        return List.copyOf(statements);
    }

    static String reviewedSql() throws Exception { return reviewedSql(definitions()); }

    private static String reviewedSql(List<Definition> statements) {
        var output = new StringBuilder("-- Review only. Incremental migration is run through Liquibase.\n");
        for (var ddl : statements) output.append("\n-- ").append(ddl.file()).append("::").append(ddl.id())
                .append("::casecircuit\n").append(ddl.sql()).append(";\n");
        return output.toString();
    }

    static String grantSql() {
        var output = new StringBuilder();
        new TreeMap<>(DELTA).forEach((table, rights) -> output.append("GRANT ").append(rights)
                .append(" ON `casecircuit_test`.`").append(table).append("` TO '").append(RUNTIME).append("'@'127.0.0.1';\n"));
        return output.toString();
    }

    private static List<List<String>> history(Connection db) throws SQLException {
        return rows(db, "SELECT ID,AUTHOR,FILENAME,MD5SUM FROM databasechangelog ORDER BY ORDEREXECUTED");
    }

    private static Set<String> tables(Connection db) throws SQLException {
        return new TreeSet<>(column(db, "SELECT LOWER(TABLE_NAME) FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA='casecircuit_test'"));
    }

    private static String identifier(String value) {
        require(value.matches("[a-z_][a-z_0-9]*"), "Unexpected SQL identifier.");
        return '`' + value + '`';
    }

    private static List<List<String>> rows(Connection db, String sql) throws SQLException {
        var rows = new ArrayList<List<String>>();
        try (var statement = db.createStatement(); var result = statement.executeQuery(sql)) {
            int width = result.getMetaData().getColumnCount();
            while (result.next()) {
                var row = new ArrayList<String>();
                for (int i = 1; i <= width; i++) row.add(result.getString(i));
                rows.add(row);
            }
        }
        return rows;
    }

    private static List<String> column(Connection db, String sql) throws SQLException {
        return rows(db, sql).stream().map(List::getFirst).toList();
    }

    private static String value(Connection db, String sql) throws SQLException {
        var result = column(db, sql);
        require(result.size() == 1 && result.getFirst() != null, "Expected an unambiguous database value.");
        return result.getFirst();
    }

    private static String password(JsonNode settings, String field) {
        var node = settings.path(field);
        require(node.isString() && !node.asText().isBlank(), "A dedicated account credential was not supplied through stdin.");
        return node.asText();
    }

    private static Path projectRoot() throws Exception {
        Path root = Path.of(System.getProperty("casecircuit.acceptance.root", "..")).toRealPath();
        require(Path.of("").toAbsolutePath().toRealPath().startsWith(root) && Files.isRegularFile(root.resolve("backend/pom.xml")),
                "Invoke the live verifier from the authorized CaseCircuit workspace.");
        return root;
    }

    private static byte[] resourceBytes(String path) throws Exception {
        try (InputStream stream = PhaseSixDatabase.class.getClassLoader().getResourceAsStream(path)) {
            require(stream != null, "A reviewed changelog resource is missing.");
            return stream.readAllBytes();
        }
    }

    private static String resource(String path) throws Exception { return new String(resourceBytes(path), StandardCharsets.UTF_8); }
    private static String sha(byte[] value) throws Exception { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value)); }
    private static JsonNode read(Path path) throws Exception { return JSON.readTree(path.toFile()); }

    private void evidence(String name, Object value) throws Exception {
        write(name, JSON.writerWithDefaultPrettyPrinter().writeValueAsString(value));
    }

    private void write(String name, String text) throws Exception {
        Files.writeString(run.resolve(name), text, StandardOpenOption.CREATE_NEW);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new GateException(message);
    }

    private static final class GateException extends IllegalStateException {
        GateException(String message) { super(message); }
    }
}
