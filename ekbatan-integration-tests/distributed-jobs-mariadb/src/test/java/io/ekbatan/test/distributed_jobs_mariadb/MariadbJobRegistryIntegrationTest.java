package io.ekbatan.test.distributed_jobs_mariadb;

import static io.ekbatan.core.config.DataSourceConfig.Builder.dataSourceConfig;
import static io.ekbatan.core.persistence.ConnectionProvider.hikariConnectionProvider;
import static io.ekbatan.distributedjobs.JobRegistry.jobRegistry;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.kagkarlsson.scheduler.Clock;
import com.github.kagkarlsson.scheduler.SystemClock;
import com.github.kagkarlsson.scheduler.task.ExecutionContext;
import com.github.kagkarlsson.scheduler.task.schedule.FixedDelay;
import com.github.kagkarlsson.scheduler.task.schedule.Schedule;
import com.github.kagkarlsson.scheduler.task.schedule.Schedules;
import io.ekbatan.core.persistence.ConnectionProvider;
import io.ekbatan.distributedjobs.DistributedJob;
import io.ekbatan.distributedjobs.JobRegistry;
import io.ekbatan.flyway.FlywayMigrator;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.TimeZone;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mariadb.MariaDBContainer;

/**
 * Ekbatan's jobs on MariaDB, where db-scheduler's {@code scheduled_tasks} has {@code DATETIME(6)}
 * times that {@code JobRegistry} writes in UTC:
 *
 * <ul>
 *   <li>a run's times are saved as UTC, whatever the JVM's zone;
 *   <li>the table takes times past 2106, where a {@code TIMESTAMP} column ends (in 2038 before
 *       MariaDB 11.5);
 *   <li>a cron pattern with no next time still gets its row: db-scheduler schedules it for the year
 *       2500, its "never", which a {@code TIMESTAMP} column refuses.
 * </ul>
 *
 * <p>The server runs on Tehran time and the JVM, for this class only, on Tokyo time - neither with
 * daylight saving - so the tests mean the same on a machine or a CI runner in UTC.
 */
@Testcontainers
class MariadbJobRegistryIntegrationTest {

    @Container
    private static final MariaDBContainer DB = new MariaDBContainer("mariadb:11.8")
            .withDatabaseName("jobs")
            .withUsername("test")
            .withPassword("test")
            .withEnv("TZ", "Asia/Tehran");

    private static TimeZone jvmZone;
    private static ConnectionProvider connectionProvider;

    @BeforeAll
    static void runTheJvmOnTokyoTime() {
        jvmZone = TimeZone.getDefault();
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Tokyo"));
        var config = dataSourceConfig()
                .jdbcUrl(DB.getJdbcUrl())
                .username(DB.getUsername())
                .password(DB.getPassword())
                .maximumPoolSize(4)
                .build();
        FlywayMigrator.migrate(config);
        // Made after the zone switch: the driver takes the JVM's zone when it connects.
        connectionProvider = hikariConnectionProvider(config);
    }

    @AfterAll
    static void restoreTheJvmZone() {
        connectionProvider.close();
        TimeZone.setDefault(jvmZone);
    }

    @AfterEach
    void emptyTheTable() throws SQLException {
        try (var connection = connectionProvider.acquire();
                var statement = connection.createStatement()) {
            statement.execute("DELETE FROM scheduled_tasks");
        }
    }

    @Test
    void a_runs_times_are_saved_as_utc_whatever_the_jvm_zone() throws Exception {
        // GIVEN - the JVM on Tokyo time, nine hours from UTC, and a job due now
        assertThat(TimeZone.getDefault().getID()).isEqualTo("Asia/Tokyo");
        var registry = registry(new NoOpJob("utc", FixedDelay.ofHours(1)), new SystemClock());

        // WHEN - it runs once
        var before = Instant.now();
        runOnce(registry, "utc");
        var after = Instant.now();

        // THEN - the server holds its finish as UTC wall time, and its next run an hour later to the
        // microsecond
        var row = row("utc");
        assertThat(row.lastSuccess()).isBetween(before, after);
        assertThat(Duration.between(row.lastSuccess(), row.executionTime())).isEqualTo(Duration.ofHours(1));
    }

    @Test
    void a_job_runs_and_is_rescheduled_in_the_year_2500() throws Exception {
        // GIVEN - the scheduler's clock in the year 2500, past 2106 where a TIMESTAMP column ends
        var start = Instant.parse("2500-06-15T10:00:00Z");
        var registry = registry(new NoOpJob("in-2500", FixedDelay.ofHours(1)), runningFrom(start));

        // WHEN
        runOnce(registry, "in-2500");

        // THEN - its run and its next run are saved, in 2500
        var row = row("in-2500");
        assertThat(row.lastSuccess()).isBetween(start, start.plus(Duration.ofMinutes(5)));
        assertThat(Duration.between(row.lastSuccess(), row.executionTime())).isEqualTo(Duration.ofHours(1));
    }

    @Test
    void a_cron_pattern_with_no_next_time_still_gets_its_row() throws Exception {
        // GIVEN - the 30th of February, which never comes, so db-scheduler schedules it for its
        // "never": the year 2500
        var registry = registry(new NoOpJob("never", Schedules.cron("0 0 0 30 2 *")), new SystemClock());

        // WHEN - start() checks that every job got its row
        try {
            registry.start();
        } finally {
            registry.stop();
        }

        // THEN
        assertThat(row("never").executionTime()).isEqualTo(Schedule.NEVER);
    }

    private static JobRegistry registry(DistributedJob job, Clock clock) {
        return jobRegistry()
                .connectionProvider(connectionProvider)
                .withJob(job)
                .pollInterval(Duration.ofMillis(100))
                .shutdownMaxWait(Duration.ofSeconds(2))
                .registerShutdownHook(false)
                .customizeScheduler(scheduler -> scheduler.clock(clock))
                .build();
    }

    /** A scheduler clock that runs on from {@code start}. */
    private static Clock runningFrom(Instant start) {
        var shift = Duration.between(Instant.now(), start);
        return () -> Instant.now().plus(shift);
    }

    /** Starts the registry, waits until the job's first run is saved, and stops it. */
    private static void runOnce(JobRegistry registry, String jobName) throws Exception {
        try {
            registry.start();
            var deadline = Instant.now().plusSeconds(15);
            while (row(jobName).lastSuccess() == null && Instant.now().isBefore(deadline)) {
                Thread.sleep(50);
            }
        } finally {
            registry.stop();
        }
        assertThat(row(jobName).lastSuccess()).as("the first run of " + jobName).isNotNull();
    }

    /** A job's times as the server holds them, read as UTC wall time. */
    private record Row(Instant executionTime, Instant lastSuccess) {}

    private static Row row(String jobName) throws SQLException {
        try (var connection = connectionProvider.acquire();
                var statement = connection.prepareStatement("SELECT CAST(execution_time AS CHAR),"
                        + " CAST(last_success AS CHAR) FROM scheduled_tasks WHERE task_name = ?")) {
            statement.setString(1, jobName);
            try (var rows = statement.executeQuery()) {
                assertThat(rows.next()).as("the row of " + jobName).isTrue();
                return new Row(asUtc(rows.getString(1)), asUtc(rows.getString(2)));
            }
        }
    }

    private static Instant asUtc(String wallTime) {
        return wallTime == null
                ? null
                : LocalDateTime.parse(wallTime.replace(' ', 'T')).toInstant(ZoneOffset.UTC);
    }

    private static final class NoOpJob extends DistributedJob {
        private final String name;
        private final Schedule schedule;

        NoOpJob(String name, Schedule schedule) {
            this.name = name;
            this.schedule = schedule;
        }

        @Override
        public String name() {
            return name;
        }

        @Override
        public Schedule schedule() {
            return schedule;
        }

        @Override
        public void execute(ExecutionContext ctx) {}
    }
}
