package io.ekbatan.core.internal;

import java.time.Duration;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Reads the duration settings Ekbatan owns from configuration. Every one of them is written as an
 * ISO-8601 duration, exactly as {@link Duration#parse(CharSequence)} reads it - {@code PT30S},
 * {@code PT10M}, {@code P7D}, {@code PT0.5S} - and nothing else. Not part of the public API - do
 * not depend on this class from outside the framework.
 *
 * <p>A bare number is refused, never read as some unit. Before, the two connection-pool settings
 * took milliseconds and the rest silently read a number as seconds, so the same {@code 10} meant
 * a different length depending on the setting. The message says what such a number used to mean,
 * so the old value converts without guesswork.
 *
 * <p>A blank value means the setting is not set, as when it is left out: it is what an unset
 * environment variable behind a placeholder gives.
 *
 * <p>Only configuration goes through here. The builders' own methods keep their types ({@code long}
 * milliseconds for the pool, {@link Duration} for the rest).
 */
public final class ConfigDurations {

    /** A number as a configuration file or a Jackson coercion writes one: {@code 600000}, {@code -5}, {@code 1.5}, {@code 1e3}. */
    private static final Pattern BARE_NUMBER = Pattern.compile("[+-]?(\\d+(\\.\\d*)?|\\.\\d+)([eE][+-]?\\d+)?");

    private ConfigDurations() {}

    /**
     * Reads a setting held as a {@link Duration}.
     *
     * @param setting the setting's name, as the message should show it.
     * @param example a typical value in ISO-8601, shown in the message.
     * @param bareNumberUnit what a bare number used to mean for this setting, shown in the message.
     * @param text the value as written; {@code null} or blank means not set.
     * @return the duration, or empty when not set.
     * @throws IllegalArgumentException if the value is not an ISO-8601 duration.
     */
    public static Optional<Duration> parse(String setting, String example, ChronoUnit bareNumberUnit, String text) {
        return read(setting, example, Optional.of(bareNumberUnit), text);
    }

    /**
     * @param bareNumberUnit what a bare number used to mean for this setting; empty for a setting
     *     that never took one, whose message then gives no old meaning.
     */
    private static Optional<Duration> read(
            String setting, String example, Optional<ChronoUnit> bareNumberUnit, String text) {
        if (text == null || text.isBlank()) {
            return Optional.empty();
        }
        // stripped as Jackson's own Duration reader did, so a trailing space a properties file
        // keeps does not turn a working value into an error
        var value = text.strip();
        if (BARE_NUMBER.matcher(value).matches()) {
            throw new IllegalArgumentException(setting + " must be an ISO-8601 duration such as " + example
                    + "; a bare number is refused"
                    + bareNumberUnit
                            .map(unit -> " (it used to mean " + unitName(unit) + ": " + oldMeaning(value, example, unit)
                                    + ")")
                            .orElse(""));
        }
        try {
            return Optional.of(Duration.parse(value));
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException(
                    setting + " must be an ISO-8601 duration such as " + example + ", but was '" + value + "'");
        }
    }

    /**
     * Reads a setting held as whole milliseconds. A value finer than a millisecond is refused
     * rather than rounded: rounding would quietly hand the pool a different value than the one
     * written.
     *
     * @param setting the setting's name, as the message should show it.
     * @param example a typical value in ISO-8601, shown in the message.
     * @param text the value as written; {@code null} or blank means not set.
     * @return the milliseconds, or empty when not set.
     * @throws IllegalArgumentException if the value is not an ISO-8601 duration, or is not a whole
     *     number of milliseconds.
     */
    public static Optional<Long> parseMillis(String setting, String example, String text) {
        return read(setting, example, Optional.of(ChronoUnit.MILLIS), text).map(duration -> millis(setting, duration));
    }

    /**
     * Reads a setting held as whole milliseconds, as {@link #parseMillis} does, for a setting that
     * came after every duration became ISO-8601 and so never took a bare number: one is refused
     * without an old meaning to convert from, which would be made up.
     *
     * @param setting the setting's name, as the message should show it.
     * @param example a typical value in ISO-8601, shown in the message.
     * @param text the value as written; {@code null} or blank means not set.
     * @return the milliseconds, or empty when not set.
     * @throws IllegalArgumentException if the value is not an ISO-8601 duration, or is not a whole
     *     number of milliseconds.
     */
    public static Optional<Long> parseNewMillis(String setting, String example, String text) {
        return read(setting, example, Optional.empty(), text).map(duration -> millis(setting, duration));
    }

    private static long millis(String setting, Duration duration) {
        if (duration.getNano() % 1_000_000 != 0) {
            throw new IllegalArgumentException(
                    setting + " must be a whole number of milliseconds, but was " + duration);
        }
        try {
            return duration.toMillis();
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException(setting + " is too long to hold in milliseconds, but was " + duration);
        }
    }

    /** {@code "600000 is PT10M"}: the number as written when it is a whole one, else the example. */
    private static String oldMeaning(String number, String example, ChronoUnit unit) {
        long amount;
        try {
            amount = Long.parseLong(number);
        } catch (NumberFormatException e) {
            var duration = Duration.parse(example);
            amount = unit == ChronoUnit.MILLIS ? duration.toMillis() : duration.toSeconds();
        }
        return amount + " is " + Duration.of(amount, unit);
    }

    private static String unitName(ChronoUnit unit) {
        return switch (unit) {
            case MILLIS -> "milliseconds";
            case SECONDS -> "seconds";
            default -> unit.toString().toLowerCase(Locale.ROOT);
        };
    }
}
