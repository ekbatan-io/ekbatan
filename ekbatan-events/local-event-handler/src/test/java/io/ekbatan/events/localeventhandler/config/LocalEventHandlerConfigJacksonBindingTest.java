package io.ekbatan.events.localeventhandler.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.exc.UnrecognizedPropertyException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Exercises the Jackson inline annotations on {@link LocalEventHandlerConfig} (and its nested
 * {@link LocalEventHandlerConfig.HandlingConfig}) via a {@link JsonMapper} configured the same
 * way the per-DI {@code ekbatanLocalEventHandlerConfig} producers configure their mapper
 * (kebab-case naming strategy + strict {@code FAIL_ON_UNKNOWN_PROPERTIES}). Each DI's producer is
 * exercised end-to-end in its own integration test; this slice verifies the annotation contract
 * in isolation without booting a DI container.
 */
class LocalEventHandlerConfigJacksonBindingTest {

    private static final JsonMapper MAPPER = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .propertyNamingStrategy(PropertyNamingStrategies.KEBAB_CASE)
            .build();

    @Test
    void defaults_returnsEmptyOptionalsAndDisabledHandling() {
        var cfg = LocalEventHandlerConfig.defaults();
        assertThat(cfg.fanoutPollDelay).isEmpty();
        assertThat(cfg.fanoutBatchSize).isEmpty();
        assertThat(cfg.handlingPollDelay).isEmpty();
        assertThat(cfg.handlingBatchSize).isEmpty();
        assertThat(cfg.handlingMaxBackoffCap).isEmpty();
        assertThat(cfg.handlingRetentionWindow).isEmpty();
        assertThat(cfg.handling).isNotNull();
        assertThat(cfg.handling.enabled).isFalse();
    }

    @Test
    void builder_setsAllKnobs() {
        var cfg = LocalEventHandlerConfig.localEventHandlerConfig()
                .fanoutPollDelay(Duration.ofMillis(200))
                .fanoutBatchSize(100)
                .handlingPollDelay(Duration.ofMillis(150))
                .handlingBatchSize(50)
                .handlingMaxBackoffCap(Duration.ofSeconds(10))
                .handlingRetentionWindow(Duration.ofHours(24))
                .handling(LocalEventHandlerConfig.HandlingConfig.handlingConfig()
                        .enabled(true)
                        .build())
                .build();

        assertThat(cfg.fanoutPollDelay).contains(Duration.ofMillis(200));
        assertThat(cfg.fanoutBatchSize).contains(100);
        assertThat(cfg.handlingPollDelay).contains(Duration.ofMillis(150));
        assertThat(cfg.handlingBatchSize).contains(50);
        assertThat(cfg.handlingMaxBackoffCap).contains(Duration.ofSeconds(10));
        assertThat(cfg.handlingRetentionWindow).contains(Duration.ofHours(24));
        assertThat(cfg.handling.enabled).isTrue();
    }

    @Test
    void builder_handlingNullKeepsDefault() {
        // Defensive: passing a null handling subtree shouldn't NPE later.
        var cfg =
                LocalEventHandlerConfig.localEventHandlerConfig().handling(null).build();
        assertThat(cfg.handling).isNotNull();
        assertThat(cfg.handling.enabled).isFalse();
    }

    @Test
    void jacksonBindsKebabCaseKeysToCamelCaseMethods() {
        // What each DI's producer feeds to Jackson after stripping the prefix -- kebab keys at
        // every level (including the nested handling sub-tree).
        var tree = new LinkedHashMap<String, Object>();
        tree.put("fanout-poll-delay", "PT0.2S");
        tree.put("fanout-batch-size", "100");
        tree.put("handling-poll-delay", "PT0.15S");
        tree.put("handling-batch-size", "50");
        tree.put("handling-max-backoff-cap", "PT10S");
        tree.put("handling-retention-window", "PT24H");
        tree.put("handling", Map.of("enabled", "true"));

        var cfg = MAPPER.convertValue(tree, LocalEventHandlerConfig.class);

        assertThat(cfg.fanoutPollDelay).contains(Duration.ofMillis(200));
        assertThat(cfg.fanoutBatchSize).contains(100);
        assertThat(cfg.handlingPollDelay).contains(Duration.ofMillis(150));
        assertThat(cfg.handlingBatchSize).contains(50);
        assertThat(cfg.handlingMaxBackoffCap).contains(Duration.ofSeconds(10));
        assertThat(cfg.handlingRetentionWindow).contains(Duration.ofHours(24));
        assertThat(cfg.handling.enabled).isTrue();
    }

    @Test
    void jacksonLeavesUnsetFieldsEmpty() {
        var cfg = MAPPER.convertValue(Map.of("fanout-poll-delay", "PT0.2S"), LocalEventHandlerConfig.class);
        assertThat(cfg.fanoutPollDelay).contains(Duration.ofMillis(200));
        assertThat(cfg.fanoutBatchSize).isEmpty();
        assertThat(cfg.handlingPollDelay).isEmpty();
        assertThat(cfg.handling.enabled).isFalse();
    }

    /**
     * A bare number used to be read as seconds - {@code 10} bound as {@code PT10S} - though no page
     * ever showed one. Now every duration here is refused unless it is ISO-8601, with what the
     * number used to mean.
     */
    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "fanout-poll-delay         | PT1S | 10 is PT10S",
                "handling-poll-delay       | PT1S | 10 is PT10S",
                "handling-max-backoff-cap  | PT5M | 10 is PT10S",
                "handling-retention-window | P7D  | 10 is PT10S"
            })
    void a_bare_number_is_refused_with_what_it_used_to_mean(String key, String example, String oldMeaning) {
        var asNumber = Map.<String, Object>of(key, 10);
        var asText = Map.<String, Object>of(key, "10");
        var message = "ekbatan.local-event-handler." + key + " must be an ISO-8601 duration such as "
                + example + "; a bare number is refused (it used to mean seconds: " + oldMeaning
                + ")";

        assertThatThrownBy(() -> MAPPER.convertValue(asNumber, LocalEventHandlerConfig.class))
                .rootCause()
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage(message);
        assertThatThrownBy(() -> MAPPER.convertValue(asText, LocalEventHandlerConfig.class))
                .rootCause()
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage(message);
    }

    @Test
    void every_duration_reads_each_form_duration_parse_reads() {
        var tree = new LinkedHashMap<String, Object>();
        tree.put("fanout-poll-delay", "pt0.2s");
        tree.put("handling-poll-delay", "PT0,15S");
        tree.put("handling-max-backoff-cap", "PT5M");
        tree.put("handling-retention-window", "P7D");

        var cfg = MAPPER.convertValue(tree, LocalEventHandlerConfig.class);

        assertThat(cfg.fanoutPollDelay).contains(Duration.ofMillis(200));
        assertThat(cfg.handlingPollDelay).contains(Duration.ofMillis(150));
        assertThat(cfg.handlingMaxBackoffCap).contains(Duration.ofMinutes(5));
        assertThat(cfg.handlingRetentionWindow).contains(Duration.ofDays(7));
    }

    @Test
    void text_that_is_not_an_iso_duration_names_the_setting() {
        assertThatThrownBy(() ->
                        MAPPER.convertValue(Map.of("handling-retention-window", "7d"), LocalEventHandlerConfig.class))
                .rootCause()
                .hasMessage("ekbatan.local-event-handler.handling-retention-window must be an ISO-8601 duration such"
                        + " as P7D, but was '7d'");
    }

    @Test
    void jackson_failsFastOnUnknownProperty() {
        var tree = Map.of("fanout-poll-delay", "PT0.2S", "not-a-real-field", "x");

        assertThatThrownBy(() -> MAPPER.convertValue(tree, LocalEventHandlerConfig.class))
                .isInstanceOf(UnrecognizedPropertyException.class)
                .hasMessageContaining("not-a-real-field");
    }
}
