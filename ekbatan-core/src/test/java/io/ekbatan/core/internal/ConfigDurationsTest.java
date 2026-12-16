package io.ekbatan.core.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.temporal.ChronoUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class ConfigDurationsTest {

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "PT30S     | PT30S",
                "PT10M     | PT10M",
                "P7D       | PT168H",
                "PT0.5S    | PT0.5S",
                "pt1h      | PT1H",
                "-PT5S     | PT-5S",
                "+PT5S     | PT5S",
                "P1DT2H    | PT26H",
                "PT0.0001S | PT0.0001S"
            })
    void reads_what_duration_parse_reads(String written, String expected) {
        assertThat(ConfigDurations.parse("x", "PT30S", ChronoUnit.SECONDS, written))
                .contains(Duration.parse(expected));
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " ", "\t"})
    void a_missing_or_blank_value_is_not_set(String written) {
        assertThat(ConfigDurations.parse("x", "PT30S", ChronoUnit.SECONDS, written))
                .isEmpty();
        assertThat(ConfigDurations.parseMillis("x", "PT30S", written)).isEmpty();
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "30            | 30 is PT30S",
                "007           | 7 is PT7S",
                "-1            | -1 is PT-1S",
                "86400         | 86400 is PT24H",
                "2.5           | 30 is PT30S",
                ".5            | 30 is PT30S",
                "99999999999999999999 | 30 is PT30S"
            })
    void a_bare_number_says_what_it_used_to_mean_in_seconds(String written, String oldMeaning) {
        assertThatThrownBy(() -> ConfigDurations.parse("ekbatan.x.wait", "PT30S", ChronoUnit.SECONDS, written))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("ekbatan.x.wait must be an ISO-8601 duration such as PT30S; a bare number is refused"
                        + " (it used to mean seconds: " + oldMeaning + ")");
    }

    @Test
    void a_bare_number_says_what_it_used_to_mean_in_milliseconds() {
        assertThatThrownBy(() -> ConfigDurations.parseMillis("idleTimeout", "PT10M", "600000"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("idleTimeout must be an ISO-8601 duration such as PT10M; a bare number is refused"
                        + " (it used to mean milliseconds: 600000 is PT10M)");
    }

    /** {@code 5s} is what people try, and it is not a bare number: no hint about what a number used to mean. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "5s",
                "30s",
                "5m",
                "10m",
                "abc",
                "1h30m",
                "600000ms",
                "P1W",
                "P1M",
                "P1Y",
                "PT",
                "P",
                "PT10",
                "ten seconds",
                "PT10S PT5S"
            })
    void anything_else_is_refused_with_the_value_written_and_no_bare_number_hint(String written) {
        assertThatThrownBy(() -> ConfigDurations.parse("ekbatan.x.wait", "PT30S", ChronoUnit.SECONDS, written))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("ekbatan.x.wait must be an ISO-8601 duration such as PT30S, but was '" + written + "'")
                .message()
                .doesNotContain("bare number");
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {"PT0.001S | 1", "PT0S | 0", "PT10M | 600000", "-PT1S | -1000", "P1D | 86400000"})
    void millis_holds_whole_milliseconds_exactly(String written, long millis) {
        assertThat(ConfigDurations.parseMillis("x", "PT10M", written)).contains(millis);
    }

    @ParameterizedTest
    @ValueSource(strings = {"PT0.0001S", "PT0.0015S", "PT1.000000001S"})
    void millis_refuses_a_fraction_of_a_millisecond_rather_than_round_it(String written) {
        assertThatThrownBy(() -> ConfigDurations.parseMillis("idleTimeout", "PT10M", written))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("idleTimeout must be a whole number of milliseconds, but was " + Duration.parse(written));
    }

    @Test
    void millis_refuses_a_duration_too_long_to_count() {
        assertThatThrownBy(() -> ConfigDurations.parseMillis("idleTimeout", "PT10M", "PT10000000000000000S"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("idleTimeout is too long to hold in milliseconds, but was "
                        + Duration.ofSeconds(10_000_000_000_000_000L));
    }

    // ----- a setting that never took a bare number: nothing it "used to mean" -----

    @ParameterizedTest
    @ValueSource(strings = {"30000", "30", "0", "-5", "1.5"})
    void new_millis_refuses_a_bare_number_without_an_old_meaning(String written) {
        assertThatThrownBy(() -> ConfigDurations.parseNewMillis("poolTimeout", "PT30S", written))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("poolTimeout must be an ISO-8601 duration such as PT30S; a bare number is refused");
    }

    @Test
    void new_millis_reads_and_refuses_everything_else_as_millis_does() {
        assertThat(ConfigDurations.parseNewMillis("poolTimeout", "PT30S", " PT5S "))
                .contains(5_000L);
        assertThat(ConfigDurations.parseNewMillis("poolTimeout", "PT30S", " ")).isEmpty();
        assertThatThrownBy(() -> ConfigDurations.parseNewMillis("poolTimeout", "PT30S", "5s"))
                .hasMessage("poolTimeout must be an ISO-8601 duration such as PT30S, but was '5s'");
        assertThatThrownBy(() -> ConfigDurations.parseNewMillis("poolTimeout", "PT30S", "PT0.0005S"))
                .hasMessage("poolTimeout must be a whole number of milliseconds, but was PT0.0005S");
    }
}
