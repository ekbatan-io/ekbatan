package io.ekbatan.core.persistence;

import static io.ekbatan.core.config.DataSourceConfig.Builder.dataSourceConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.zaxxer.hikari.HikariDataSource;
import io.ekbatan.core.config.DataSourceConfig;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledInNativeImage;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@link ConnectionProvider#hikariConnectionProvider} hands the pool timeout and the max lifetime
 * to HikariCP every time: the configured ones, or the documented 30 seconds and 30 minutes - never
 * HikariCP's defaults, which a {@code hikaricp.configurationFile} system property can change from
 * outside.
 */
class ConnectionProviderTest {

    /**
     * Building a pool sets the JVM-wide login timeout from its pool timeout, and the MySQL and
     * MariaDB drivers take that as their limit on connecting; it is put back for the tests after.
     */
    private int loginTimeoutBefore;

    @BeforeEach
    void rememberTheLoginTimeout() {
        loginTimeoutBefore = DriverManager.getLoginTimeout();
    }

    @AfterEach
    void putTheLoginTimeoutBack() {
        DriverManager.setLoginTimeout(loginTimeoutBefore);
    }

    // HikariCP reads its configuration file by reflection the native image does not register.
    @DisabledInNativeImage
    @Test
    void a_pool_left_without_a_pool_timeout_waits_ekbatans_30_seconds_whatever_hikaricp_is_told(@TempDir Path dir)
            throws Exception {
        // GIVEN - HikariCP's own default changed from outside, as its configuration file can
        var file = Files.writeString(dir.resolve("hikari.properties"), "connectionTimeout=5000\n");
        System.setProperty("hikaricp.configurationFile", file.toString());
        try (var provider =
                ConnectionProvider.hikariConnectionProvider(neverConnecting().build())) {

            // WHEN
            var waits = ((HikariDataSource) provider.getDataSource()).getConnectionTimeout();

            // THEN
            assertThat(waits).isEqualTo(30_000L);
        } finally {
            System.clearProperty("hikaricp.configurationFile");
        }
    }

    @Test
    void a_configured_pool_timeout_reaches_the_pool() {
        // GIVEN
        var config = neverConnecting().poolTimeout(1_500).build();

        // WHEN
        try (var provider = ConnectionProvider.hikariConnectionProvider(config)) {

            // THEN
            assertThat(((HikariDataSource) provider.getDataSource()).getConnectionTimeout())
                    .isEqualTo(1_500L);
        }
    }

    // HikariCP reads its configuration file by reflection the native image does not register.
    @DisabledInNativeImage
    @Test
    void a_pool_left_without_a_max_lifetime_keeps_30_minutes_whatever_hikaricp_is_told(@TempDir Path dir)
            throws Exception {
        // GIVEN - HikariCP's own default changed from outside, as its configuration file can
        var file = Files.writeString(dir.resolve("hikari.properties"), "maxLifetime=600000\n");
        System.setProperty("hikaricp.configurationFile", file.toString());
        try (var provider =
                ConnectionProvider.hikariConnectionProvider(neverConnecting().build())) {

            // WHEN
            var lifetime = ((HikariDataSource) provider.getDataSource()).getMaxLifetime();

            // THEN
            assertThat(lifetime).isEqualTo(1_800_000L);
        } finally {
            System.clearProperty("hikaricp.configurationFile");
        }
    }

    @Test
    void a_configured_max_lifetime_reaches_the_pool() {
        // GIVEN
        var config = neverConnecting().maxLifetime(300_000).build();

        // WHEN
        try (var provider = ConnectionProvider.hikariConnectionProvider(config)) {

            // THEN
            assertThat(((HikariDataSource) provider.getDataSource()).getMaxLifetime())
                    .isEqualTo(300_000L);
        }
    }

    /** A pool that never connects: it keeps no idle connections, and nothing asks for one. */
    private static DataSourceConfig.Builder neverConnecting() {
        return dataSourceConfig()
                .jdbcUrl("jdbc:postgresql://127.0.0.1:1/none")
                .username("app")
                .minimumIdle(0);
    }
}
