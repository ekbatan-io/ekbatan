# Multi-database (PostgreSQL / MySQL / MariaDB)

Ekbatan supports PostgreSQL, MySQL, and MariaDB out of the box. Most of the framework is dialect-agnostic — the differences are concentrated in three places: column types in your migrations, JOOQ converters in your repository field constants, and the codegen container that introspects your schema at build time.

For the *what & why* of codegen (generated classes, converters, modeling rationale), see [JOOQ codegen](jooq-codegen.md). For the per-dialect build-tool syntax, see [JOOQ codegen on Gradle](../gradle/jooq-codegen.md) (`build.gradle.kts`) or [JOOQ codegen on Maven](../maven/jooq-codegen.md) (`pom.xml`). This page covers everything else.

## Always UTC

Every timestamp Ekbatan writes is UTC. This is enforced project-wide and is **not** negotiable per-table.

- **SQL column type — use `TIMESTAMP`, never `TIMESTAMPTZ`.** PostgreSQL's `TIMESTAMP WITHOUT TIME ZONE`, MySQL/MariaDB's `DATETIME(6)`. `InstantConverter` turns each `Instant` into UTC wall time in Java and back, so plain `TIMESTAMP` round-trips with Java `Instant` whatever zone the database server or the JVM runs in. Mixing `TIMESTAMP` and `TIMESTAMPTZ` within Ekbatan creates subtle JOOQ codegen and converter inconsistencies.
- **The database's own clock** — what a zone outside UTC changes is the clock your own SQL reads: `NOW()`, `CURRENT_TIMESTAMP` and `LOCALTIMESTAMP` then read local time, hours away from the UTC values Ekbatan wrote. Ekbatan itself never reads that clock. Whose zone it follows depends on the database:
  - **MySQL/MariaDB: the server's.** Run the server in UTC (`TZ=UTC` on the container or machine). Where you can't, set each connection's zone under [`data-source-properties`](connecting.md#data-source-properties): `sessionVariables: "time_zone='+00:00'"`.
  - **PostgreSQL: the JVM's.** Its driver sets each session to the JVM's zone when it connects, over the server's and over `options=-c TimeZone=...`. Run the JVM in UTC (`-Duser.timezone=UTC`), or compare with `NOW() AT TIME ZONE 'UTC'`.
- **No driver time-zone setting.** Not MySQL's `serverTimezone` or `connectionTimeZone`: whenever the JVM is outside UTC, MySQL's driver then stores Ekbatan's values shifted by the JVM's offset, while reading them back still looks right. MariaDB's driver has no `serverTimezone`, and ignores it.
- **TestContainers** — always configure `.withEnv("TZ", "UTC")`.

Ekbatan's integration tests check each of these against real PostgreSQL, MySQL and MariaDB servers on Tehran time, written by a JVM on Tokyo time.

## Column-type cheatsheet

The reference for what DDL type, what `SQLDataType`, and what JOOQ converter to use for each Java type, per dialect. **Always consult this table before writing migrations or repository field definitions.**

| Java type | PostgreSQL DDL | PG `SQLDataType` | MariaDB DDL | MariaDB `SQLDataType` | MySQL DDL | MySQL `SQLDataType` | Converter |
|---|---|---|---|---|---|---|---|
| `UUID` | `UUID` | `UUID.class` | `UUID` | `UUID.class` | `CHAR(36) CHARACTER SET ascii` | `SQLDataType.CHAR(36).asConvertedDataType(new UuidStringConverter())` | `UuidStringConverter` (MySQL only) |
| `ObjectNode` | `JSONB` | `SQLDataType.JSONB.asConvertedDataType(new JSONBObjectNodeConverter())` | `JSON` | `SQLDataType.JSON.asConvertedDataType(new JSONObjectNodeConverter())` | `JSON` | `SQLDataType.JSON.asConvertedDataType(new JSONObjectNodeConverter())` | `JSONBObjectNodeConverter` (PG) / `JSONObjectNodeConverter` (MariaDB+MySQL) |
| `Instant` | `TIMESTAMP` | `SQLDataType.LOCALDATETIME.asConvertedDataType(new InstantConverter())` | `DATETIME(6)` | same | `DATETIME(6)` | same | `InstantConverter` (all dialects) |
| `String` | `VARCHAR(N)` / `TEXT` | `String.class` | same | same | same | same | none |
| `Boolean` | `BOOLEAN` | `Boolean.class` | `BOOLEAN` (alias for `TINYINT(1)`) | `Boolean.class` | `BOOLEAN` (alias for `TINYINT(1)`) | `Boolean.class` | none |
| `Long` | `BIGINT` | `Long.class` | `BIGINT` | `Long.class` | `BIGINT` | `Long.class` | none |
| `Integer` | `INT` | `Integer.class` | `INT` | `Integer.class` | `INT` | `Integer.class` | none |
| `BigDecimal` | `DECIMAL(p, s)` | `BigDecimal.class` | `DECIMAL(p, s)` | `BigDecimal.class` | `DECIMAL(p, s)` | `BigDecimal.class` | none |

### Why MySQL needs `CHARACTER SET ascii` on UUID columns

UUID strings are pure 7-bit ASCII (8-4-4-4-12 hex with hyphens). Pinning the charset to ASCII keeps each char at one byte (vs. 3–4 under `utf8mb4`), tightens index locality, and avoids accidental collation rules being applied. PostgreSQL's native `UUID` and MariaDB's `UUID` (≥ 10.7) bypass charset entirely.

### Why MariaDB JSON columns still need a converter

MariaDB stores `JSON` as `LONGTEXT` with a CHECK constraint internally, and the JDBC driver reports the type accordingly.

This affects **code generation only**. A hand-declared field such as `SQLDataType.JSON.asConvertedDataType(new JSONObjectNodeConverter())` tells jOOQ the type rather than asking the database, so it is unaffected. Codegen takes the reported type, which on MariaDB is `LONGTEXT` -> `CLOB` -> `DataType<String>`; matching on `(?i:JSON)` therefore never fires, and widening to `(?i:JSON|LONGTEXT)` matches but does not compile, because the shared converters are `Converter<JSON, ..>`.

Add `withName("JSON")` to rewrite the generated type back, and match by column expression:

```kotlin
ForcedType()
    .withName("JSON")
    .withUserType("tools.jackson.databind.node.ObjectNode")
    .withConverter("io.ekbatan.core.persistence.jooq.converter.JSONObjectNodeConverter")
    .withIncludeExpression(".*\\.my_json_column")
```

MariaDB only - MySQL reports `JSON` correctly and keeps `withIncludeTypes("(?i:JSON)")`. See [JOOQ codegen on Gradle](../gradle/jooq-codegen.md) (for `generateJooqClasses { … }`) or [JOOQ codegen on Maven](../maven/jooq-codegen.md) (for `<forcedType>`) for the full block.

### Why MySQL UUID converter is `CHAR(36)`-shaped, not `BINARY(16)`

Ekbatan picks the human-readable form to keep query logs, raw JDBC dumps, and cross-dialect IDs grep-able. The `BINARY(16)` form is more compact but is not the framework's default. `UuidBinaryConverter` ships as a supported opt-in for applications that want it — it is public API under `io.ekbatan.core.persistence.jooq.converter.mysql` and covered by tests; it simply isn't wired into any of the framework's own migrations.

## Schema vs database

In PostgreSQL, `eventlog` is a **schema** inside the connected database — created via `CREATE SCHEMA IF NOT EXISTS eventlog;` in a Flyway migration. No init script needed.

In MariaDB and MySQL, "schema" and "database" are synonyms; there is no second-level grouping. The `eventlog` namespace becomes a separate database. Two consequences:

1. The named test database (e.g. `testdb`) is created by `MARIADB_DATABASE` / `MYSQL_DATABASE`. The `eventlog` database must be created separately, via the very first Flyway migration:
   ```sql
   -- V0000__create_eventlog_schema.sql
   CREATE DATABASE IF NOT EXISTS eventlog;
   ```
2. The named test user (e.g. `test`) only has rights on the named database by default. Use a docker-entrypoint init script mounted at `/docker-entrypoint-initdb.d/`:
   ```sql
   -- mariadb_init.sql / mysql_init.sql
   GRANT ALL PRIVILEGES ON *.* TO 'test'@'%';
   FLUSH PRIVILEGES;
   ```
   Mount it via `withCopyFileToContainer(MountableFile.forClasspathResource("mariadb_init.sql"), "/docker-entrypoint-initdb.d/mariadb_init.sql")`. The script runs as root before the container becomes ready.

   Don't put privilege grants in Flyway migrations — they require root, and Flyway connects as the test user.

## Partial indexes (PostgreSQL only)

The framework's PG migrations use partial indexes to keep "due / pending" sweep queries cheap:

```sql
CREATE INDEX events_pending_fanout
    ON eventlog.events (event_type, event_date)
    WHERE delivered = FALSE;

CREATE INDEX event_notifications_due
    ON eventlog.event_notifications (next_retry_at)
    WHERE state IN ('PENDING', 'FAILED');
```

For the MariaDB/MySQL equivalents, **drop the `WHERE` clause** and keep the predicate columns in the full index: `(delivered, event_type, event_date)` for fan-out and `(state, next_retry_at)` for due notifications.

## Repository field-definition pattern (cross-dialect repos)

**An application usually doesn't need this.** It runs on one database, so write its repositories
for that one. This pattern is for code that has to run on whichever database it is given, such as
a library shared by services on different databases, or Ekbatan's own event repositories (below).

When a repository targets multiple dialects, define field constants in three parallel sets — `PG_*`, `MARIADB_*`, `MYSQL_*` — but **only for fields whose `SQLDataType` actually differs** (UUID and JSON columns). Keep dialect-neutral fields (`String`, `Instant`, `Boolean`, `Integer`, `Long`) as a single shared constant.

In the constructor, switch on `dialect.family()`:

```java
if (defaultTm.dialect.family() == SQLDialect.MYSQL) {
    this.idField = MYSQL_ID;
    this.payloadField = MYSQL_PAYLOAD;
    // …
} else if (defaultTm.dialect.family() == SQLDialect.MARIADB) {
    this.idField = MARIADB_ID;
    this.payloadField = MARIADB_PAYLOAD;
    // …
} else {
    this.idField = PG_ID;
    this.payloadField = PG_PAYLOAD;
    // …
}
```

Reference implementations: `ekbatan-core/.../single_table_json/EventEntityRepository` and `ekbatan-events/local-event-handler/.../EventEntityRepository`.

## Adding a new database

1. Create a test subproject under `ekbatan-integration-tests/core-repo` (use an existing PG/MySQL/MariaDB module as a template).
2. Author dialect-specific Flyway migrations in `src/test/resources/db/migration`.
3. If the dialect needs new converters, add them under `ekbatan-core/.../persistence/jooq/converter/<dialect>/`.
4. Implement a `DummyRepository` for the new dialect with the right field-constant set.
5. Create a test runner extending `BaseRepositoryTest`.
6. If the dialect requires new SQL strategies (e.g. a different idiom for batch update), branch on `dialect.family()` in `AbstractRepository`.
7. Add the per-dialect codegen block to the new test module — [Gradle](../gradle/jooq-codegen.md) (`build.gradle.kts`) or [Maven](../maven/jooq-codegen.md) (`pom.xml`).

## See also

- [JOOQ codegen](jooq-codegen.md) — what codegen generates, the seven framework converters, per-dialect modeling rationale
- [JOOQ codegen on Gradle](../gradle/jooq-codegen.md) — the per-dialect `build.gradle.kts` blocks
- [JOOQ codegen on Maven](../maven/jooq-codegen.md) — the equivalent `pom.xml` plugin chain
- [Repositories on JOOQ](repositories.md) — how field constants and converters fit together
- [The outbox: atomic state + events](../concepts/outbox.md) — the framework's canonical schema this page enables you to author
- [Framework tables](tables.md) — the on-disk shape of `eventlog.events` and friends
- [GraalVM native-image](../runtime/native-image.md) — Flyway and JDBC driver native-image considerations
