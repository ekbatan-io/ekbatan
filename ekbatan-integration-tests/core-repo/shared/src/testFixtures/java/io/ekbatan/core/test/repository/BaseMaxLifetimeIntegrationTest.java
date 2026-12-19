package io.ekbatan.core.test.repository;

import static org.assertj.core.api.Assertions.assertThat;

import io.ekbatan.core.config.DataSourceConfig;
import io.ekbatan.core.persistence.ConnectionProvider;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.util.Map;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.JdbcDatabaseContainer;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code maxLifetime} against a real database: once a connection is older than the configured
 * lifetime and nobody is using it, the pool closes it, and the next caller gets a new database
 * session - after about half a minute for {@code PT30S}, the shortest HikariCP honours, where the
 * default would keep the same session for 30 minutes.
 *
 * <p>The configuration is read the way a configuration file gives it, so {@code PT30S} is followed
 * from the text all the way to the pool.
 */
public abstract class BaseMaxLifetimeIntegrationTest {

    private final JdbcDatabaseContainer<?> db;

    /**
     * Building a pool sets the JVM-wide login timeout from its pool timeout, and the MySQL and
     * MariaDB drivers take that as their limit on connecting; it is put back so the tests after
     * this one in the same JVM connect as they did before.
     */
    private int loginTimeoutBefore;

    protected BaseMaxLifetimeIntegrationTest(JdbcDatabaseContainer<?> db) {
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
    void a_connection_older_than_the_max_lifetime_gives_way_to_a_new_session() throws Exception {
        // GIVEN - a pool of one whose connection may live 30 seconds
        var config = JsonMapper.builder()
                .build()
                .convertValue(
                        Map.of(
                                "jdbcUrl", db.getJdbcUrl(),
                                "username", db.getUsername(),
                                "password", db.getPassword(),
                                "maximumPoolSize", 1,
                                "maxLifetime", "PT30S"),
                        DataSourceConfig.class);
        var started = System.nanoTime();
        try (var pool = ConnectionProvider.hikariConnectionProvider(config)) {
            var first = sessionOf(pool, config.dialect);

            // AND - before the lifetime is up, the pool lends that same session again
            assertThat(sessionOf(pool, config.dialect)).isEqualTo(first);

            // WHEN - the lifetime passes while nobody holds the connection
            var deadline = started + Duration.ofSeconds(45).toNanos();
            var session = first;
            while (session == first && System.nanoTime() < deadline) {
                Thread.sleep(500);
                session = sessionOf(pool, config.dialect);
            }
            var replacedAfter = Duration.ofNanos(System.nanoTime() - started);

            // THEN - a new session, once the first had lived 22.5 to 30 seconds: HikariCP takes a
            // random amount, up to a quarter, off each connection's lifetime
            assertThat(session).as("the session after the lifetime").isNotEqualTo(first);
            assertThat(replacedAfter).isBetween(Duration.ofSeconds(22), Duration.ofSeconds(45));
        }
    }

    /** The database's own id for the session behind the connection the pool lends next. */
    private static long sessionOf(ConnectionProvider pool, SQLDialect dialect) throws SQLException {
        var sql = dialect == SQLDialect.POSTGRES ? "SELECT pg_backend_pid()" : "SELECT CONNECTION_ID()";
        var connection = pool.acquire();
        try (var statement = connection.createStatement();
                var result = statement.executeQuery(sql)) {
            result.next();
            return result.getLong(1);
        } finally {
            pool.release(connection);
        }
    }
}
