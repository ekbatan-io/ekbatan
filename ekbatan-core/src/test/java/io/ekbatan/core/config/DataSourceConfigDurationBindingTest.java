package io.ekbatan.core.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.dataformat.javaprop.JavaPropsMapper;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * The two pool timeouts read from configuration: written as ISO-8601 durations, held as the
 * milliseconds the builder takes. Bound through the mapper every DI integration uses, where each
 * value arrives as text, and through a plain {@link YAMLMapper}, where a number arrives as a number.
 */
class DataSourceConfigDurationBindingTest {

    /** The mapper each DI's {@code EkbatanCoreConfiguration} binds with. */
    private static final JavaPropsMapper PROPERTIES = JavaPropsMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();

    private static final YAMLMapper YAML = YAMLMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();

    private static DataSourceConfig bind(String setting, String value) {
        var props = new Properties();
        props.setProperty("jdbcUrl", "jdbc:postgresql://localhost:5432/db");
        props.setProperty("username", "app");
        props.setProperty(setting, value);
        try {
            return PROPERTIES.readPropertiesAs(props, DataSourceConfig.class);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static DataSourceConfig bindYaml(String line) {
        return YAML.readValue("""
                jdbcUrl: jdbc:postgresql://localhost:5432/db
                username: app
                %s
                """.formatted(line), DataSourceConfig.class);
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "PT10M      | 600000",
                "pt10m      | 600000",
                "PT0.5S     | 500",
                "PT0,25S    | 250",
                "PT1H30M    | 5400000",
                "P1D        | 86400000",
                "PT0S       | 0",
                "'  PT10M ' | 600000"
            })
    void idle_timeout_reads_an_iso_duration_as_milliseconds(String written, long millis) {
        assertThat(bind("idleTimeout", written).idleTimeout).contains(millis);
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {"PT0S | 0", "PT2S | 2000", "PT1M | 60000"})
    void leak_detection_threshold_reads_an_iso_duration_as_milliseconds(String written, long millis) {
        assertThat(bind("leakDetectionThreshold", written).leakDetectionThreshold)
                .contains(millis);
    }

    @Test
    void both_read_from_yaml_too() {
        var config = bindYaml("idleTimeout: PT10M\nleakDetectionThreshold: PT1M");

        assertThat(config.idleTimeout).contains(600_000L);
        assertThat(config.leakDetectionThreshold).contains(60_000L);
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "600000 | 600000 is PT10M",
                "60000  | 60000 is PT1M",
                "0      | 0 is PT0S",
                "-5     | -5 is PT-0.005S",
                "+5     | 5 is PT0.005S",
                // not a whole number: the hint falls back to the example
                "1.5    | 600000 is PT10M",
                "1e3    | 600000 is PT10M"
            })
    void a_bare_number_is_refused_with_what_it_used_to_mean(String written, String oldMeaning) {
        assertThatThrownBy(() -> bind("idleTimeout", written))
                .rootCause()
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("idleTimeout must be an ISO-8601 duration such as PT10M; a bare number is refused"
                        + " (it used to mean milliseconds: " + oldMeaning + ")");
    }

    @Test
    void a_number_written_as_a_number_is_refused_too() {
        assertThatThrownBy(() -> bindYaml("leakDetectionThreshold: 60000"))
                .rootCause()
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("leakDetectionThreshold must be an ISO-8601 duration such as PT1M; a bare number is"
                        + " refused (it used to mean milliseconds: 60000 is PT1M)");
    }

    /** Only a real number gets the bare-number hint: {@code 5s} is what people try, and it is not one. */
    @ParameterizedTest
    @ValueSource(strings = {"5s", "10m", "abc", "10 minutes", "600000ms", "P1W", "PT"})
    void text_that_is_not_an_iso_duration_is_refused_without_the_bare_number_hint(String written) {
        assertThatThrownBy(() -> bind("idleTimeout", written))
                .rootCause()
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("idleTimeout must be an ISO-8601 duration such as PT10M, but was '" + written + "'")
                .message()
                .doesNotContain("bare number");
    }

    @ParameterizedTest
    @ValueSource(strings = {"PT0.0005S", "PT1.0000001S"})
    void a_fraction_of_a_millisecond_is_refused_not_rounded(String written) {
        assertThatThrownBy(() -> bind("idleTimeout", written))
                .rootCause()
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("idleTimeout must be a whole number of milliseconds, but was PT");
    }

    @Test
    void a_duration_too_long_for_milliseconds_is_refused() {
        assertThatThrownBy(() -> bind("idleTimeout", "PT10000000000000000S"))
                .rootCause()
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("idleTimeout is too long to hold in milliseconds, but was PT");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   "})
    void a_blank_value_leaves_the_setting_unset(String written) {
        // what an unset environment variable behind a placeholder gives; it used to read as 0
        assertThat(bind("idleTimeout", written).idleTimeout).isEmpty();
        assertThat(bind("leakDetectionThreshold", written).leakDetectionThreshold)
                .isEmpty();
    }

    @Test
    void the_range_rules_stay_as_they_were() {
        assertThatThrownBy(() -> bind("idleTimeout", "-PT1S")).rootCause().hasMessage("idleTimeout cannot be negative");
        assertThatThrownBy(() -> bind("leakDetectionThreshold", "PT1S"))
                .rootCause()
                .hasMessageStartingWith("leakDetectionThreshold must be 0 (disabled) or at least 2000 ms");
    }

    @Test
    void the_builder_still_takes_milliseconds() {
        var config = DataSourceConfig.Builder.dataSourceConfig()
                .jdbcUrl("jdbc:postgresql://localhost:5432/db")
                .username("app")
                .idleTimeout(600_000)
                .leakDetectionThreshold(60_000)
                .build();

        assertThat(config.idleTimeout).contains(600_000L);
        assertThat(config.leakDetectionThreshold).contains(60_000L);
    }
}
