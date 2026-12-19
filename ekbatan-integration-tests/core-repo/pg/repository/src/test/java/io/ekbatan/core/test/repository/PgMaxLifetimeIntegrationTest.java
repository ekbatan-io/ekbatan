package io.ekbatan.core.test.repository;

import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** {@link BaseMaxLifetimeIntegrationTest} on PostgreSQL. */
@Testcontainers
class PgMaxLifetimeIntegrationTest extends BaseMaxLifetimeIntegrationTest {

    @Container
    private static final PostgreSQLContainer DB = new PostgreSQLContainer("postgres:latest")
            .withDatabaseName("lifetime")
            .withUsername("test")
            .withPassword("test")
            .withEnv("TZ", "UTC");

    PgMaxLifetimeIntegrationTest() {
        super(DB);
    }
}
