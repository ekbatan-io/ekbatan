package io.ekbatan.core.test.repository;

import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

/** {@link BaseMaxLifetimeIntegrationTest} on MySQL. */
@Testcontainers
class MysqlMaxLifetimeIntegrationTest extends BaseMaxLifetimeIntegrationTest {

    @Container
    private static final MySQLContainer DB = new MySQLContainer("mysql:9.4.0")
            .withDatabaseName("lifetime")
            .withUsername("test")
            .withPassword("test")
            .withEnv("TZ", "UTC");

    MysqlMaxLifetimeIntegrationTest() {
        super(DB);
    }
}
