package io.ekbatan.core.test.repository;

import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

/** {@link BasePoolTimeoutIntegrationTest} on MySQL. */
@Testcontainers
class MysqlPoolTimeoutIntegrationTest extends BasePoolTimeoutIntegrationTest {

    @Container
    private static final MySQLContainer DB = new MySQLContainer("mysql:9.4.0")
            .withDatabaseName("pool")
            .withUsername("test")
            .withPassword("test")
            .withEnv("TZ", "UTC");

    MysqlPoolTimeoutIntegrationTest() {
        super(DB);
    }
}
