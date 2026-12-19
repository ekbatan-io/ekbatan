package io.ekbatan.core.test.repository;

import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mariadb.MariaDBContainer;

/** {@link BaseMaxLifetimeIntegrationTest} on MariaDB. */
@Testcontainers
class MariadbMaxLifetimeIntegrationTest extends BaseMaxLifetimeIntegrationTest {

    @Container
    private static final MariaDBContainer DB = new MariaDBContainer("mariadb:latest")
            .withDatabaseName("lifetime")
            .withUsername("test")
            .withPassword("test")
            .withEnv("TZ", "UTC");

    MariadbMaxLifetimeIntegrationTest() {
        super(DB);
    }
}
