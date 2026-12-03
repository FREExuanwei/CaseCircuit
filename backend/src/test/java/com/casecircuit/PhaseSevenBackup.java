package com.casecircuit;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

import tools.jackson.databind.json.JsonMapper;

/** Read-only source snapshots and an offline compiler for the independent restore database. */
public final class PhaseSevenBackup {
    private static final String SOURCE = "casecircuit_test";
    private static final String TARGET = "casecircuit_restore_test";
    private static final String COLLATION = "utf8mb4_0900_as_cs";
    private static final String USER = SOURCE + "_migrator";
    private static final String JDBC = "jdbc:mysql://127.0.0.1:3306/" + SOURCE
            + "?sslMode=REQUIRED&connectTimeout=5000&socketTimeout=20000&connectionTimeZone=UTC&allowMultiQueries=false";
    private static final Set<String> TABLES = Set.of("users", "tenants", "tenant_memberships", "tenant_invitations", "roles",
            "permissions", "role_permissions", "membership_roles", "tenant_ticket_counters", "idempotency_records", "audit_logs",
            "platform_governance", "databasechangelog", "databasechangeloglock", "ticket_categories", "tickets", "ticket_assignments",
            "ticket_status_histories", "ticket_triage_histories", "ticket_comments", "business_calendars", "business_calendar_exceptions",
            "sla_policies", "ticket_sla_cycles", "sla_milestones", "notification_outbox", "notifications", "ticket_attachments");
    private static final int MAX_BYTES = 16 * 1024 * 1024;
    private static final int MAX_ROWS = 50_000;
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Pattern ENGINE = Pattern.compile(
            "\\) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs(?: ROW_FORMAT=[A-Z]+)?");
    private static final Pattern FOREIGN_KEY = Pattern.compile("  (CONSTRAINT `([A-Za-z0-9_]+)` FOREIGN KEY \\((`[A-Za-z0-9_]+`(?:, ?`[A-Za-z0-9_]+`)*)\\)"
            + " REFERENCES `([a-z_]+)` \\((`[A-Za-z0-9_]+`(?:, ?`[A-Za-z0-9_]+`)*)\\)"
            + "(?: ON (?:DELETE|UPDATE) (?:RESTRICT|NO ACTION)){0,2})");
    private static final Pattern FORBIDDEN_DDL = Pattern.compile("(?i)\\b(?:SELECT|ALTER|DROP|TRUNCATE|USE|DATABASE|TABLESPACE|DIRECTORY|OUTFILE|INFILE|DEFINER)\\b");

    public record Column(String name, boolean binary, boolean generated) {}
    public record Table(String name, String ddl, List<Column> columns, List<List<String>> rows) {}
    public record Archive(String format, String source, String version, String tlsCipher, String collation, List<Table> tables) {}
    record Structure(String create, List<String> constraints) {}
    public record Check(String table, int rows, String rowHash, String ddlHash, String rowQuery) {}
    public record Plan(String source, String target, String version, String tlsCipher, List<String> statements,
                       List<Check> checks, int foreignKeys, List<List<String>> history) {}

    public static void main(String[] args) {
        try {
            require(args.length == 1 && Set.of("snapshot", "review").contains(args[0]), "Unexpected backup command.");
            Path root = Path.of(System.getProperty("casecircuit.acceptance.root", "..")).toRealPath();
            require(Path.of("").toAbsolutePath().toRealPath().startsWith(root), "Run in the authorized CaseCircuit project.");
            var history = JSON.readTree(root.resolve(".integration/phase-6-mysql/migration.json").toFile()).path("history");
            require(history.isArray() && history.size() == 29, "The verified phase-six migration history is missing.");
            if (args[0].equals("snapshot")) {
                var credential = JSON.readTree(System.in).path("migrator");
                require(credential.isString() && !credential.asText().isBlank(), "The source credential was not supplied through stdin.");
                var archive = snapshot(credential.asText());
                byte[] encoded = JSON.writeValueAsBytes(archive);
                require(encoded.length <= MAX_BYTES, "The local in-memory backup exceeds the size bound.");
                require(JSON.valueToTree(archiveHistory(archive)).equals(history), "Source changeset IDs, paths or checksums changed.");
                System.out.write(encoded);
            } else {
                byte[] encoded = System.in.readNBytes(MAX_BYTES + 1);
                require(encoded.length > 0 && encoded.length <= MAX_BYTES, "The local in-memory backup exceeds the size bound.");
                var archive = JSON.readValue(encoded, Archive.class);
                var plan = review(archive);
                require(JSON.valueToTree(plan.history()).equals(history), "Backup changeset IDs, paths or checksums changed.");
                System.out.write(JSON.writeValueAsBytes(plan));
            }
        } catch (Exception failure) {
            System.err.println("STOP backup " + failure.getClass().getSimpleName());
            if (failure instanceof GateFailure) System.err.println(failure.getMessage());
            if (failure instanceof java.sql.SQLException sql) {
                System.err.printf("SQLState=%s vendorCode=%d%n", sql.getSQLState(), sql.getErrorCode());
            }
            System.exit(1);
        }
    }

    private static Archive snapshot(String password) throws Exception {
        var settings = new Properties();
        settings.setProperty("user", USER);
        settings.setProperty("password", password);
        try (var db = DriverManager.getConnection(JDBC, settings)) {
            require(rows(db, "SELECT DATABASE(),VERSION(),@@port,CURRENT_USER(),@@SESSION.foreign_key_checks")
                    .equals(List.of(List.of(SOURCE, "9.7.2", "3306", USER + "@127.0.0.1", "1"))),
                    "Source database, version, identity or FK checks differ.");
            var status = rows(db, "SHOW SESSION STATUS LIKE 'Ssl_cipher'");
            require(status.size() == 1 && status.getFirst().get(1).matches("TLS_[A-Z0-9_]+"), "Source TLS did not negotiate.");
            String cipher = status.getFirst().get(1);
            require(rows(db, "SELECT DEFAULT_COLLATION_NAME FROM INFORMATION_SCHEMA.SCHEMATA WHERE SCHEMA_NAME='casecircuit_test'")
                    .equals(List.of(List.of(COLLATION))), "The source schema collation differs.");
            try (var command = db.createStatement()) {
                command.execute("SET SESSION time_zone='+00:00'");
                command.execute("SET SESSION TRANSACTION ISOLATION LEVEL REPEATABLE READ");
                command.execute("START TRANSACTION WITH CONSISTENT SNAPSHOT, READ ONLY");
            }
            var inventory = rows(db, "SELECT LOWER(TABLE_NAME),TABLE_TYPE,ENGINE FROM INFORMATION_SCHEMA.TABLES"
                    + " WHERE TABLE_SCHEMA='casecircuit_test' ORDER BY LOWER(TABLE_NAME)");
            require(inventory.stream().allMatch(row -> row.get(1).equals("BASE TABLE") && row.get(2).equals("InnoDB"))
                    && new TreeSet<>(inventory.stream().map(List::getFirst).toList()).equals(new TreeSet<>(TABLES)),
                    "Source table inventory or engine differs from the verified project schema.");
            require(rows(db, "SELECT COUNT(*) FROM databasechangeloglock WHERE LOCKED=0").equals(List.of(List.of("1"))),
                    "The source migration lock is held or missing.");
            var data = new ArrayList<Table>();
            int rowsTotal = 0;
            for (String name : new TreeSet<>(TABLES)) {
                var fields = rows(db, "SELECT COLUMN_NAME,DATA_TYPE,GENERATION_EXPRESSION FROM INFORMATION_SCHEMA.COLUMNS"
                        + " WHERE TABLE_SCHEMA='casecircuit_test' AND LOWER(TABLE_NAME)='" + name + "' ORDER BY ORDINAL_POSITION");
                var columns = fields.stream().map(row -> new Column(row.get(0), Set.of("binary", "varbinary", "tinyblob", "blob",
                        "mediumblob", "longblob", "bit").contains(row.get(1)), row.get(2) != null && !row.get(2).isEmpty())).toList();
                var names = columns.stream().map(column -> hex(column.name())).toList();
                int count = Integer.parseInt(rows(db, "SELECT COUNT(*) FROM " + identifier(name)).getFirst().getFirst());
                require(count >= 0 && count <= MAX_ROWS - rowsTotal, "The source exceeds the authorized backup row bound.");
                var content = rows(db, "SELECT " + String.join(",", names) + " FROM " + identifier(name) + " LIMIT " + (count + 1));
                require(content.size() == count, "Source data changed during snapshot.");
                rowsTotal += count;
                content.sort((left, right) -> canonical(left).compareTo(canonical(right)));
                var ddl = rows(db, "SHOW CREATE TABLE " + identifier(name)).getFirst().get(1).replace("\r\n", "\n").strip();
                structure(name, ddl);
                data.add(new Table(name, ddl, columns, content));
            }
            try (var statement = db.createStatement()) { statement.execute("ROLLBACK"); }
            return new Archive("CaseCircuit-logical-v1", SOURCE, "9.7.2", cipher, COLLATION, data);
        }
    }

    static Plan review(Archive archive) throws Exception {
        require(archive.format().equals("CaseCircuit-logical-v1") && archive.source().equals(SOURCE)
                && archive.version().equals("9.7.2") && archive.collation().equals(COLLATION)
                && archive.tlsCipher().matches("TLS_[A-Z0-9_]+"), "Backup metadata is outside the independent restore scope.");
        require(archive.tables().size() == TABLES.size()
                && new TreeSet<>(archive.tables().stream().map(Table::name).toList()).equals(new TreeSet<>(TABLES)),
                "Backup table inventory differs.");
        var creates = new ArrayList<String>();
        var imports = new ArrayList<String>();
        var keys = new ArrayList<String>();
        var checks = new ArrayList<Check>();
        int rowCount = 0;
        for (var table : archive.tables()) {
            var definition = structure(table.name(), table.ddl());
            creates.add(definition.create() + ';');
            keys.addAll(definition.constraints());
            require(!table.columns().isEmpty() && table.columns().stream().map(Column::name).distinct().count() == table.columns().size(),
                    "Backup columns are empty or duplicate.");
            var writable = new ArrayList<Integer>();
            var columnNames = new ArrayList<String>();
            var hashes = new ArrayList<String>();
            for (int i = 0; i < table.columns().size(); i++) {
                if (table.columns().get(i).generated()) continue;
                writable.add(i);
                columnNames.add(identifier(table.columns().get(i).name()));
            }
            require(!writable.isEmpty() && table.rows().size() <= MAX_ROWS - rowCount, "Backup row count or writable columns are invalid.");
            rowCount += table.rows().size();
            String insert = "INSERT INTO " + identifier(table.name()) + " (" + String.join(",", columnNames) + ") VALUES ";
            for (var row : table.rows()) {
                require(row.size() == table.columns().size(), "Backup row width differs.");
                require(row.stream().allMatch(value -> value == null || validHex(value)), "Backup value is outside the reviewed encoding.");
                hashes.add(hash(canonical(row)));
                var values = writable.stream().map(i -> literal(row.get(i), table.columns().get(i).binary())).toList();
                imports.add(insert + '(' + String.join(",", values) + ");");
            }
            hashes.sort(String::compareTo);
            String fields = String.join(",", table.columns().stream().map(column -> "COALESCE(" + hex(column.name()) + ",'-')").toList());
            checks.add(new Check(table.name(), table.rows().size(), hash(String.join("\n", hashes)), hash(canonicalDdl(table.ddl())),
                    "SELECT SHA2(CONCAT_WS(':'," + fields + "),256) FROM " + identifier(table.name()) + " ORDER BY 1;"));
        }
        var statements = new ArrayList<>(creates);
        statements.addAll(imports);
        statements.addAll(keys);
        return new Plan(SOURCE, TARGET, archive.version(), archive.tlsCipher(), statements, checks, keys.size(), archiveHistory(archive));
    }

    private static List<List<String>> archiveHistory(Archive archive) {
        var table = archive.tables().stream().filter(item -> item.name().equals("databasechangelog")).findFirst().orElseThrow();
        String[] fields = {"ID", "AUTHOR", "FILENAME", "MD5SUM", "ORDEREXECUTED"};
        var indexes = new LinkedHashMap<String, Integer>();
        for (int i = 0; i < table.columns().size(); i++) indexes.put(table.columns().get(i).name().toUpperCase(java.util.Locale.ROOT), i);
        for (String field : fields) require(indexes.containsKey(field), "Liquibase history has an unexpected column layout.");
        var values = new ArrayList<List<String>>();
        for (var raw : table.rows()) {
            var row = new ArrayList<String>();
            for (String field : fields) {
                var hex = raw.get(indexes.get(field));
                require(hex != null && validHex(hex), "Liquibase history has a missing or invalid value.");
                row.add(new String(HexFormat.of().parseHex(hex), StandardCharsets.UTF_8));
            }
            values.add(row);
        }
        values.sort(java.util.Comparator.comparingInt(row -> Integer.parseInt(row.getLast())));
        return values.stream().map(row -> List.copyOf(row.subList(0, 4))).toList();
    }

    static Structure structure(String table, String ddl) {
        require(TABLES.contains(table), "Unknown restore table.");
        String[] lines = ddl.split("\n");
        require(lines.length >= 3 && lines[0].equals("CREATE TABLE " + identifier(table) + " (")
                && ENGINE.matcher(lines[lines.length - 1]).matches() && !ddl.contains(";") && !ddl.contains("/*")
                && !ddl.contains("--") && !ddl.contains("#") && !ddl.contains("`.`") && !FORBIDDEN_DDL.matcher(ddl).find(),
                "Source CREATE TABLE definition contains unapproved syntax.");
        var fields = new ArrayList<String>();
        var foreignKeys = new ArrayList<String>();
        for (int i = 1; i < lines.length - 1; i++) {
            String line = lines[i].stripTrailing();
            if (line.endsWith(",")) line = line.substring(0, line.length() - 1);
            var key = FOREIGN_KEY.matcher(line);
            if (key.matches()) {
                require(TABLES.contains(key.group(4)), "A foreign key references a table outside the source inventory.");
                foreignKeys.add("ALTER TABLE " + identifier(table) + " ADD " + key.group(1) + ';');
                continue;
            }
            require(line.matches("  (?:`[A-Za-z0-9_]+` .+|PRIMARY KEY .+|UNIQUE KEY .+|KEY .+|CONSTRAINT `[A-Za-z0-9_]+` CHECK .+)"),
                    "A source table definition contains an unreviewed clause.");
            require(!line.contains("FOREIGN KEY") && !line.contains("REFERENCES"), "A foreign key clause could not be scoped.");
            fields.add(line);
        }
        return new Structure(lines[0] + '\n' + String.join(",\n", fields) + '\n' + lines[lines.length - 1], foreignKeys);
    }

    static String canonicalDdl(String ddl) {
        return String.join("\n", ddl.replace("\r\n", "\n").strip().lines().map(String::stripTrailing)
                .map(line -> line.endsWith(",") ? line.substring(0, line.length() - 1) : line).sorted().toList());
    }

    private static String literal(String value, boolean binary) {
        if (value == null) return "NULL";
        String hex = "X'" + value + "'";
        return binary ? hex : "CONVERT(" + hex + " USING utf8mb4)";
    }

    private static String canonical(List<String> row) {
        return String.join(":", row.stream().map(value -> value == null ? "-" : value).toList());
    }

    private static boolean validHex(String value) {
        if ((value.length() & 1) != 0) return false;
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            if (!(ch >= '0' && ch <= '9' || ch >= 'A' && ch <= 'F')) return false;
        }
        return true;
    }

    private static String hex(String column) { return "HEX(CAST(" + identifier(column) + " AS BINARY))"; }

    private static String identifier(String value) {
        require(value.matches("[A-Za-z_][A-Za-z_0-9]*"), "Backup contains an unexpected SQL identifier.");
        return '`' + value + '`';
    }

    private static List<List<String>> rows(Connection db, String sql) throws Exception {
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

    private static String hash(String value) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
    }

    private static void require(boolean condition, String detail) {
        if (!condition) throw new GateFailure(detail);
    }

    private static final class GateFailure extends IllegalStateException {
        GateFailure(String message) { super(message); }
    }
}
