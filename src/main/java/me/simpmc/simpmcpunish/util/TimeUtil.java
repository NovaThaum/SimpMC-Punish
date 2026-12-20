package me.simpmc.simpmcpunish.util;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Duration parsing helpers.
 *
 * <p>The parser accepts the concatenated form used by the plugin's commands,
 * for example {@code 30m}, {@code 6h}, {@code 7d}, {@code 1h30m}. Every part
 * must match the {@code <number><unit>} syntax and the whole input must be
 * consumed, otherwise the duration is rejected. Results are capped to
 * {@link #MAX_DURATION_MILLIS} so callers never have to deal with overflow.</p>
 */
public final class TimeUtil {
    /** Sentinel returned when a duration is invalid or means "permanent". */
    public static final long INVALID = -1L;

    /** Upper bound for temporary punishments: 100 years. */
    public static final long MAX_DURATION_MILLIS = Duration.ofDays(365L * 100L).toMillis();

    private static final Pattern SEGMENT = Pattern.compile("(\\d{1,9})([smhdwMy])");
    private static final Pattern PERMANENT = Pattern.compile("(?i)permanent|perm|forever|-1|永久");

    private static final long SECOND = 1000L;
    private static final long MINUTE = 60L * SECOND;
    private static final long HOUR = 60L * MINUTE;
    private static final long DAY = 24L * HOUR;
    private static final long WEEK = 7L * DAY;
    private static final long MONTH = 30L * DAY;
    private static final long YEAR = 365L * DAY;

    private TimeUtil() {
    }

    /**
     * Parses a temporary duration.
     *
     * @return milliseconds greater than zero, or {@link #INVALID} when the input
     *         is blank, malformed, zero-length or denotes a permanent duration
     */
    public static long parseDurationMillis(String input) {
        if (input == null) {
            return INVALID;
        }
        String value = input.trim();
        if (value.isEmpty() || isPermanent(value)) {
            return INVALID;
        }
        Matcher matcher = SEGMENT.matcher(value);
        long total = 0L;
        int consumed = 0;
        while (matcher.find()) {
            if (matcher.start() != consumed) {
                return INVALID;
            }
            consumed = matcher.end();
            long amount;
            try {
                amount = Long.parseLong(matcher.group(1));
            } catch (NumberFormatException exception) {
                return INVALID;
            }
            long unitMultiplier = switch (matcher.group(2)) {
                case "s" -> SECOND;
                case "m" -> MINUTE;
                case "h" -> HOUR;
                case "d" -> DAY;
                case "w" -> WEEK;
                case "M" -> MONTH;
                case "y" -> YEAR;
                default -> -1L;
            };
            if (unitMultiplier < 0L) {
                return INVALID;
            }
            try {
                total = Math.addExact(total, Math.multiplyExact(amount, unitMultiplier));
            } catch (ArithmeticException overflow) {
                return INVALID;
            }
            if (total > MAX_DURATION_MILLIS) {
                return INVALID;
            }
        }
        if (consumed == 0 || consumed != value.length() || total <= 0L) {
            return INVALID;
        }
        return total;
    }

    /** Returns whether the token denotes a permanent duration. */
    public static boolean isPermanent(String input) {
        return input != null && PERMANENT.matcher(input.trim()).matches();
    }

    /** Converts a parsed duration into an expiry instant, or {@code null} for permanent. */
    public static Instant getExpiryInstant(long durationMillis) {
        if (durationMillis <= 0L) {
            return null;
        }
        return Instant.now().plusMillis(durationMillis);
    }

    /** Parses a duration from user input and returns an expiry instant. */
    public static Optional<Instant> parseExpiry(String input) {
        long millis = parseDurationMillis(input);
        return millis <= 0L ? Optional.empty() : Optional.of(Instant.now().plusMillis(millis));
    }

}
