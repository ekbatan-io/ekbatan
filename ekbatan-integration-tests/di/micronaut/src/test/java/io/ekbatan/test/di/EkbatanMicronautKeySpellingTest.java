package io.ekbatan.test.di;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.ekbatan.micronaut.EkbatanCoreConfiguration;
import io.micronaut.context.ApplicationContext;
import io.micronaut.context.env.Environment;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Reads a real {@code application.yml} through Micronaut's own YAML loader - the way an
 * application reads its configuration at startup, without starting its beans - with the keys
 * written in each spelling Micronaut accepts: camelCase, kebab-case and snake_case.
 *
 * <p>Here rather than in {@code ekbatan-di-micronaut}, whose tests have no YAML parser: this
 * module already has snakeyaml on its classpath. No database is needed.
 */
class EkbatanMicronautKeySpellingTest {

    @ParameterizedTest
    @ValueSource(strings = {"dataSourceProperties", "data-source-properties", "data_source_properties"})
    void driver_settings_arrive_exactly_as_written_under_every_container_spelling(String container, @TempDir Path dir)
            throws IOException {
        // GIVEN - driver settings whose names a reader could change: capitals, a dot, a dash, an underscore
        var yaml = """
                ekbatan:
                  sharding:
                    defaultShard:
                      group: 0
                      member: 0
                    groups:
                      - group: 0
                        name: default
                        members:
                          - member: 0
                            configs:
                              primaryConfig:
                                jdbcUrl: jdbc:postgresql://h/db
                                %s:
                                  ApplicationName: orders
                                  ha.enableJMX: jmx
                                  some-kebab-name: kebab
                                  some_snake_name: snake
                                  UPPER_NAME: upper
                                  sslmode: require
                """.formatted(container);

        withApplicationYml(dir, yaml, env -> {
            // WHEN
            var settings = new EkbatanCoreConfiguration()
                    .ekbatanShardingConfig(env)
                    .groups
                    .get(0)
                    .members
                    .get(0)
                    .primaryConfig()
                    .dataSourceProperties;

            // THEN - every setting, its name and value exactly as written
            assertThat(settings)
                    .containsExactlyInAnyOrderEntriesOf(Map.of(
                            "ApplicationName", "orders",
                            "ha.enableJMX", "jmx",
                            "some-kebab-name", "kebab",
                            "some_snake_name", "snake",
                            "UPPER_NAME", "upper",
                            "sslmode", "require"));
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"dataSourceProperties", "data-source-properties", "data_source_properties"})
    void a_snake_case_config_name_reads_like_the_kebab_case_one(String container, @TempDir Path dir)
            throws IOException {
        // GIVEN - two configs named in snake_case, each with its own driver setting
        var yaml = """
                ekbatan:
                  sharding:
                    default_shard:
                      group: 0
                      member: 0
                    groups:
                      - group: 0
                        name: default
                        members:
                          - member: 0
                            configs:
                              primary_config:
                                jdbc_url: jdbc:postgresql://h/db
                                maximum_pool_size: 7
                                %1$s:
                                  ApplicationName: orders
                              jobs_config:
                                jdbc_url: jdbc:postgresql://h/jobs
                                %1$s:
                                  ApplicationName: orders-jobs
                """.formatted(container);

        withApplicationYml(dir, yaml, env -> {
            // WHEN
            var member = new EkbatanCoreConfiguration()
                    .ekbatanShardingConfig(env)
                    .groups
                    .get(0)
                    .members
                    .get(0);

            // THEN - each read under its canonical name, its driver setting with it
            assertThat(member.configs).containsOnlyKeys("primaryConfig", "jobsConfig");
            assertThat(member.primaryConfig().jdbcUrl).isEqualTo("jdbc:postgresql://h/db");
            assertThat(member.primaryConfig().maximumPoolSize).isEqualTo(7);
            assertThat(member.primaryConfig().dataSourceProperties)
                    .containsExactly(Map.entry("ApplicationName", "orders"));
            assertThat(member.configFor("jobsConfig").orElseThrow().jdbcUrl).isEqualTo("jdbc:postgresql://h/jobs");
            assertThat(member.configFor("jobsConfig").orElseThrow().dataSourceProperties)
                    .containsExactly(Map.entry("ApplicationName", "orders-jobs"));
        });
    }

    @Test
    void the_jobs_and_local_event_handler_settings_read_in_snake_case(@TempDir Path dir) throws IOException {
        // GIVEN
        var yaml = """
                ekbatan:
                  jobs:
                    polling_interval: PT1S
                    heartbeat_interval: PT2S
                    shutdown_max_wait: PT5S
                  local_event_handler:
                    fanout_poll_delay: PT0.2S
                    fanout_batch_size: 100
                    handling_poll_delay: PT0.3S
                    handling:
                      enabled: true
                """;

        withApplicationYml(dir, yaml, env -> {
            // WHEN
            var jobs = new EkbatanCoreConfiguration().ekbatanJobsConfig(env);
            var localEventHandler = new EkbatanCoreConfiguration().ekbatanLocalEventHandlerConfig(env);

            // THEN
            assertThat(jobs.pollingInterval).contains(Duration.ofSeconds(1));
            assertThat(jobs.heartbeatInterval).contains(Duration.ofSeconds(2));
            assertThat(jobs.shutdownMaxWait).contains(Duration.ofSeconds(5));

            // AND
            assertThat(localEventHandler.fanoutPollDelay).contains(Duration.ofMillis(200));
            assertThat(localEventHandler.fanoutBatchSize).contains(100);
            assertThat(localEventHandler.handlingPollDelay).contains(Duration.ofMillis(300));
            assertThat(localEventHandler.handling.enabled).isTrue();
        });
    }

    @Test
    void every_duration_in_a_real_application_yml_reads_iso_8601(@TempDir Path dir) throws IOException {
        // GIVEN - each Ekbatan duration written the one way it is read, next to a driver setting
        // that keeps the driver's own unit
        var yaml = """
                ekbatan:
                  sharding:
                    defaultShard:
                      group: 0
                      member: 0
                    groups:
                      - group: 0
                        name: default
                        members:
                          - member: 0
                            configs:
                              primaryConfig:
                                jdbcUrl: jdbc:postgresql://h/db
                                idle-timeout: PT10M
                                leakDetectionThreshold: PT0S
                                dataSourceProperties:
                                  connectTimeout: 10
                  jobs:
                    polling-interval: PT0.5S
                  local-event-handler:
                    handling-retention-window: P7D
                """;

        withApplicationYml(dir, yaml, env -> {
            // WHEN
            var primary = new EkbatanCoreConfiguration()
                    .ekbatanShardingConfig(env)
                    .groups
                    .get(0)
                    .members
                    .get(0)
                    .primaryConfig();

            // THEN - the pool's in milliseconds, the driver's untouched
            assertThat(primary.idleTimeout).contains(600_000L);
            assertThat(primary.leakDetectionThreshold).contains(0L);
            assertThat(primary.dataSourceProperties).containsExactly(Map.entry("connectTimeout", "10"));
            assertThat(new EkbatanCoreConfiguration().ekbatanJobsConfig(env).pollingInterval)
                    .contains(Duration.ofMillis(500));
            assertThat(new EkbatanCoreConfiguration().ekbatanLocalEventHandlerConfig(env).handlingRetentionWindow)
                    .contains(Duration.ofDays(7));
        });
    }

    @Test
    void a_bare_number_in_a_real_application_yml_is_refused(@TempDir Path dir) throws IOException {
        // GIVEN - the numbers YAML reads as numbers, as the old pool settings were written
        var yaml = """
                ekbatan:
                  sharding:
                    defaultShard:
                      group: 0
                      member: 0
                    groups:
                      - group: 0
                        name: default
                        members:
                          - member: 0
                            configs:
                              primaryConfig:
                                jdbcUrl: jdbc:postgresql://h/db
                                idleTimeout: 600000
                  jobs:
                    polling-interval: 10
                """;

        withApplicationYml(dir, yaml, env -> {
            // WHEN / THEN - refused, saying what the number used to mean
            assertThatThrownBy(() -> new EkbatanCoreConfiguration().ekbatanShardingConfig(env))
                    .rootCause()
                    .hasMessage("idleTimeout must be an ISO-8601 duration such as PT10M; a bare number is refused"
                            + " (it used to mean milliseconds: 600000 is PT10M)");
            assertThatThrownBy(() -> new EkbatanCoreConfiguration().ekbatanJobsConfig(env))
                    .rootCause()
                    .hasMessage("ekbatan.jobs.polling-interval must be an ISO-8601 duration such as PT10S; a bare"
                            + " number is refused (it used to mean seconds: 10 is PT10S)");
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"poolTimeout", "pool-timeout", "pool_timeout"})
    void the_pool_timeout_in_a_real_application_yml_reads_in_every_spelling(String key, @TempDir Path dir)
            throws IOException {
        // GIVEN
        var yaml = withPrimarySetting(key + ": PT5S");

        withApplicationYml(dir, yaml, env -> {
            // WHEN
            var primary = new EkbatanCoreConfiguration()
                    .ekbatanShardingConfig(env)
                    .groups
                    .get(0)
                    .members
                    .get(0)
                    .primaryConfig();

            // THEN - held as the milliseconds the pool takes
            assertThat(primary.poolTimeout).isEqualTo(5_000L);
        });
    }

    @Test
    void a_real_application_yml_without_a_pool_timeout_gets_30_seconds(@TempDir Path dir) throws IOException {
        withApplicationYml(dir, withPrimarySetting("username: app"), env -> assertThat(new EkbatanCoreConfiguration()
                        .ekbatanShardingConfig(env)
                        .groups
                        .get(0)
                        .members
                        .get(0)
                        .primaryConfig()
                        .poolTimeout)
                .isEqualTo(30_000L));
    }

    @Test
    void a_bare_pool_timeout_in_a_real_application_yml_is_refused_without_an_old_unit(@TempDir Path dir)
            throws IOException {
        // GIVEN - a number, which YAML reads as a number; this setting never took one
        withApplicationYml(dir, withPrimarySetting("pool-timeout: 30000"), env -> {
            // WHEN / THEN
            assertThatThrownBy(() -> new EkbatanCoreConfiguration().ekbatanShardingConfig(env))
                    .rootCause()
                    .hasMessage("poolTimeout must be an ISO-8601 duration such as PT30S; a bare number is refused");
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"connectionTimeout", "connection-timeout", "connection_timeout"})
    void hikaris_name_in_a_real_application_yml_is_refused_with_a_pointer(String key, @TempDir Path dir)
            throws IOException {
        // GIVEN - HikariCP's name for the pool timeout
        withApplicationYml(dir, withPrimarySetting(key + ": PT5S"), env -> {
            // WHEN / THEN - refused, never dropped without a word
            assertThatThrownBy(() -> new EkbatanCoreConfiguration().ekbatanShardingConfig(env))
                    .rootCause()
                    .hasMessage("connectionTimeout is HikariCP's name for this setting; write poolTimeout"
                            + " (pool-timeout) instead");
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"maxLifetime", "max-lifetime", "max_lifetime"})
    void the_max_lifetime_in_a_real_application_yml_reads_in_every_spelling(String key, @TempDir Path dir)
            throws IOException {
        // GIVEN
        var yaml = withPrimarySetting(key + ": PT20M");

        withApplicationYml(dir, yaml, env -> {
            // WHEN
            var primary = new EkbatanCoreConfiguration()
                    .ekbatanShardingConfig(env)
                    .groups
                    .get(0)
                    .members
                    .get(0)
                    .primaryConfig();

            // THEN - held as the milliseconds the pool takes
            assertThat(primary.maxLifetime).isEqualTo(1_200_000L);
        });
    }

    @Test
    void a_real_application_yml_without_a_max_lifetime_gets_30_minutes(@TempDir Path dir) throws IOException {
        withApplicationYml(dir, withPrimarySetting("username: app"), env -> assertThat(new EkbatanCoreConfiguration()
                        .ekbatanShardingConfig(env)
                        .groups
                        .get(0)
                        .members
                        .get(0)
                        .primaryConfig()
                        .maxLifetime)
                .isEqualTo(1_800_000L));
    }

    @Test
    void a_bare_max_lifetime_in_a_real_application_yml_is_refused_without_an_old_unit(@TempDir Path dir)
            throws IOException {
        // GIVEN - a number, which YAML reads as a number; this setting never took one
        withApplicationYml(dir, withPrimarySetting("max-lifetime: 1800000"), env -> {
            // WHEN / THEN
            assertThatThrownBy(() -> new EkbatanCoreConfiguration().ekbatanShardingConfig(env))
                    .rootCause()
                    .hasMessage("maxLifetime must be an ISO-8601 duration such as PT30M; a bare number is refused");
        });
    }

    /** A one-shard {@code application.yml} whose primary config also holds {@code setting}. */
    private static String withPrimarySetting(String setting) {
        return """
                ekbatan:
                  sharding:
                    defaultShard:
                      group: 0
                      member: 0
                    groups:
                      - group: 0
                        name: default
                        members:
                          - member: 0
                            configs:
                              primaryConfig:
                                jdbcUrl: jdbc:postgresql://h/db
                                %s
                """.formatted(setting);
    }

    /**
     * Runs {@code body} against a Micronaut {@link Environment} that read {@code yaml} as its
     * {@code application.yml} from {@code dir}, without starting the bean container.
     */
    private static void withApplicationYml(Path dir, String yaml, Consumer<Environment> body) throws IOException {
        Files.writeString(dir.resolve("application.yml"), yaml);
        var ctx = ApplicationContext.builder()
                .overrideConfigLocations("file:" + dir)
                .build();
        try {
            var env = ctx.getEnvironment();
            env.start();
            body.accept(env);
        } finally {
            ctx.close();
        }
    }
}
