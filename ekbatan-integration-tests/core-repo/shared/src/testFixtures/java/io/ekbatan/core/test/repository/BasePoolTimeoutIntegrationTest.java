package io.ekbatan.core.test.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import io.ekbatan.core.config.DataSourceConfig;
import io.ekbatan.core.persistence.ConnectionProvider;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLTransientConnectionException;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.JdbcDatabaseContainer;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code poolTimeout} against a real database: with a pool of one whose only connection is held,
 * the next caller waits the configured time for a connection and then fails - about a second for
 * {@code PT1S}, where HikariCP's own default would keep it waiting 30.
 *
 * <p>The configuration is read the way a configuration file gives it, so {@code PT1S} is followed
 * from the text all the way to the pool.
 */
public abstract class BasePoolTimeoutIntegrationTest {

    private final JdbcDatabaseContainer<?> db;

    /**
     * Building a pool sets the JVM-wide login timeout from its pool timeout - 1 second here - and
     * the MySQL and MariaDB drivers take that as their limit on connecting; it is put back so the
     * tests after this one in the same JVM connect as they did before.
     */
    private int loginTimeoutBefore;

    protected BasePoolTimeoutIntegrationTest(JdbcDatabaseContainer<?> db) {
        this.db = db;
    }

    @BeforeEach
    void rememberTheLoginTimeout() {
        loginTimeoutBefore = DriverManager.getLoginTimeout();
    }

    @AfterEach
    void putTheLoginTimeoutBack() {
        DriverManager.setLoginTimeout(loginTimeoutBefore);
    }

    @Test
    void a_caller_waits_the_pool_timeout_for_a_connection_and_then_fails() {
        // GIVEN - a pool of one, its only connection held
        var config = JsonMapper.builder()
                .build()
                .convertValue(
                        Map.of(
                                "jdbcUrl", db.getJdbcUrl(),
                                "username", db.getUsername(),
                                "password", db.getPassword(),
                                "maximumPoolSize", 1,
                                "poolTimeout", "PT1S"),
                        DataSourceConfig.class);
        try (var pool = ConnectionProvider.hikariConnectionProvider(config)) {
            var held = theOnlyConnection(pool);
            try {
                // WHEN
                var started = System.nanoTime();
                var thrown = catchThrowable(pool::acquire);
                var waited = Duration.ofNanos(System.nanoTime() - started);

                // THEN - it failed after about the second it was given, not HikariCP's 30
                assertThat(thrown)
                        .rootCause()
                        .isInstanceOf(SQLTransientConnectionException.class)
                        .hasMessageContaining("request timed out");
                assertThat(waited).isBetween(Duration.ofMillis(900), Duration.ofSeconds(5));
            } finally {
                pool.release(held);
            }
        }
    }

    /**
     * The pool opens its one connection in the background, and the first caller has only the same
     * second to get it; a first login that takes longer on a busy machine gets a few more tries,
     * so the test fails only on the wait it measures.
     */
    private static Connection theOnlyConnection(ConnectionProvider pool) {
        for (var attempt = 1; ; attempt++) {
            try {
                return pool.acquire();
            } catch (RuntimeException slowFirstLogin) {
                if (attempt == 10) {
                    throw slowFirstLogin;
                }
            }
        }
    }
}
