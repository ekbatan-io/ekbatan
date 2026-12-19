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
 * The pool's durations - its three timeouts and the max lifetime - read from configuration:
 * written as ISO-8601 durations, held as the milliseconds the builder takes. Bound through the mapper every DI integration uses, where each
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

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {"PT30S | 30000", "pt5s | 5000", "PT0.25S | 250", "PT1M | 60000", "'  PT1S ' | 1000"})
    void pool_timeout_reads_an_iso_duration_as_milliseconds(String written, long millis) {
        assertThat(bind("poolTimeout", written).poolTimeout).isEqualTo(millis);
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {"PT30M | 1800000", "pt5m | 300000", "PT30S | 30000", "PT1H | 3600000", "'  PT10M ' | 600000"})
    void max_lifetime_reads_an_iso_duration_as_milliseconds(String written, long millis) {
        assertThat(bind("maxLifetime", written).maxLifetime).isEqualTo(millis);
    }

    @Test
    void all_four_read_from_yaml_too() {
        var config =
                bindYaml("idleTimeout: PT10M\npoolTimeout: PT5S\nmaxLifetime: PT20M\nleakDetectionThreshold: PT1M");

        assertThat(config.idleTimeout).contains(600_000L);
        assertThat(config.poolTimeout).isEqualTo(5_000L);
        assertThat(config.maxLifetime).isEqualTo(1_200_000L);
        assertThat(config.leakDetectionThreshold).contains(60_000L);
    }

    @Test
    void a_configuration_without_a_pool_timeout_gets_30_seconds() {
        assertThat(bindYaml("idleTimeout: PT10M").poolTimeout).isEqualTo(30_000L);
    }

    @Test
    void a_configuration_without_a_max_lifetime_gets_30_minutes() {
        assertThat(bindYaml("idleTimeout: PT10M").maxLifetime).isEqualTo(1_800_000L);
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

    /** The pool timeout never took a bare number, so there is no old meaning to give. */
    @ParameterizedTest
    @ValueSource(strings = {"30000", "30", "0"})
    void a_bare_pool_timeout_is_refused_without_an_old_meaning(String written) {
        assertThatThrownBy(() -> bind("poolTimeout", written))
                .rootCause()
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("poolTimeout must be an ISO-8601 duration such as PT30S; a bare number is refused");
        assertThatThrownBy(() -> bindYaml("poolTimeout: " + written))
                .rootCause()
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("poolTimeout must be an ISO-8601 duration such as PT30S; a bare number is refused");
    }

    /** Nor did the max lifetime: there is no old meaning to give either. */
    @ParameterizedTest
    @ValueSource(strings = {"1800000", "1800", "0"})
    void a_bare_max_lifetime_is_refused_without_an_old_meaning(String written) {
        assertThatThrownBy(() -> bind("maxLifetime", written))
                .rootCause()
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("maxLifetime must be an ISO-8601 duration such as PT30M; a bare number is refused");
        assertThatThrownBy(() -> bindYaml("maxLifetime: " + written))
                .rootCause()
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("maxLifetime must be an ISO-8601 duration such as PT30M; a bare number is refused");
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
        assertThat(bind("poolTimeout", written).poolTimeout).isEqualTo(30_000L); // its default
        assertThat(bind("maxLifetime", written).maxLifetime).isEqualTo(1_800_000L); // its default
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
    void the_pool_timeout_range_holds_for_configuration_too() {
        assertThatThrownBy(() -> bind("poolTimeout", "PT0S"))
                .rootCause()
                .hasMessage("poolTimeout must be more than zero (left out, it is 30 seconds)");
        assertThatThrownBy(() -> bind("poolTimeout", "PT0.249S"))
                .rootCause()
                .hasMessage("poolTimeout must be at least 250 ms (PT0.25S), HikariCP's floor");
        assertThat(bind("poolTimeout", "PT0.25S").poolTimeout).isEqualTo(250L);
    }

    @Test
    void the_max_lifetime_range_holds_for_configuration_too() {
        assertThatThrownBy(() -> bind("maxLifetime", "PT0S"))
                .rootCause()
                .hasMessage("maxLifetime must be more than zero (left out, it is 30 minutes); for practically no"
                        + " limit, write a long duration such as P30D");
        assertThatThrownBy(() -> bind("maxLifetime", "-PT30M"))
                .rootCause()
                .hasMessage("maxLifetime must be more than zero (left out, it is 30 minutes); for practically no"
                        + " limit, write a long duration such as P30D");
        assertThatThrownBy(() -> bind("maxLifetime", "PT29.999S"))
                .rootCause()
                .hasMessage("maxLifetime must be at least 30 seconds (PT30S); HikariCP replaces anything shorter"
                        + " with 30 minutes");
        assertThat(bind("maxLifetime", "PT30S").maxLifetime).isEqualTo(30_000L);
        assertThat(bind("maxLifetime", "P30D").maxLifetime).isEqualTo(2_592_000_000L);
    }

    // ----- HikariCP's name for the pool timeout -----

    /** Every value, a blank one too: the name is what is wrong. */
    @ParameterizedTest
    @ValueSource(strings = {"PT5S", "30000", ""})
    void hikaris_name_for_the_pool_timeout_is_refused_with_a_pointer_to_ekbatans(String written) {
        assertThatThrownBy(() -> bind("connectionTimeout", written))
                .rootCause()
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage(
                        "connectionTimeout is HikariCP's name for this setting; write poolTimeout (pool-timeout) instead");
    }

    @Test
    void hikaris_name_is_refused_even_by_a_reader_that_drops_unknown_fields() {
        // GIVEN - a reader that ignores what it does not know, as Jackson 3 does unless told not to
        var lenient = YAMLMapper.builder()
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .build();
        var yaml = """
                jdbcUrl: jdbc:postgresql://localhost:5432/db
                username: app
                %s: PT5S
                """;

        // WHEN / THEN - an unknown name goes without a word: the default stays
        assertThat(lenient.readValue(yaml.formatted("someTimeout"), DataSourceConfig.class).poolTimeout)
                .isEqualTo(30_000L);

        // AND - HikariCP's does not
        assertThatThrownBy(() -> lenient.readValue(yaml.formatted("connectionTimeout"), DataSourceConfig.class))
                .rootCause()
                .hasMessage(
                        "connectionTimeout is HikariCP's name for this setting; write poolTimeout (pool-timeout) instead");
    }

    @Test
    void the_builder_still_takes_milliseconds() {
        var config = DataSourceConfig.Builder.dataSourceConfig()
                .jdbcUrl("jdbc:postgresql://localhost:5432/db")
                .username("app")
                .idleTimeout(600_000)
                .poolTimeout(5_000)
                .maxLifetime(1_200_000)
                .leakDetectionThreshold(60_000)
                .build();

        assertThat(config.idleTimeout).contains(600_000L);
        assertThat(config.poolTimeout).isEqualTo(5_000L);
        assertThat(config.maxLifetime).isEqualTo(1_200_000L);
        assertThat(config.leakDetectionThreshold).contains(60_000L);
    }
}
