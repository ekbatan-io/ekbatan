package io.ekbatan.core.test.repository;

import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mariadb.MariaDBContainer;

/** {@link BasePoolTimeoutIntegrationTest} on MariaDB. */
@Testcontainers
class MariadbPoolTimeoutIntegrationTest extends BasePoolTimeoutIntegrationTest {

    @Container
    private static final MariaDBContainer DB = new MariaDBContainer("mariadb:latest")
            .withDatabaseName("pool")
            .withUsername("test")
            .withPassword("test")
            .withEnv("TZ", "UTC");

    MariadbPoolTimeoutIntegrationTest() {
        super(DB);
    }
}
