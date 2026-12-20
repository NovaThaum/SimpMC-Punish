package me.simpmc.simpmcpunish.util;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import net.kyori.adventure.text.Component;

/**
 * Formats durations and dates using {@code messages.yml} so server owners can
 * localise user-facing time text.
 */
public final class DurationText {
    private static final long SECOND = 1000L;
    private static final long MINUTE = 60L * SECOND;
    private static final long HOUR = 60L * MINUTE;
    private static final long DAY = 24L * HOUR;

    private final MessagesManager messages;

    public DurationText(MessagesManager messages) {
        this.messages = messages;
    }

    /** Formats a duration in milliseconds; negative means permanent. */
    public String format(long millis) {
        if (millis < 0L) {
            return this.messages.raw("duration.permanent", "永久");
        }
        if (millis == 0L) {
            return this.messages.raw("duration.expired", "已过期");
        }
        long days = millis / DAY;
        long hours = millis % DAY / HOUR;
        long minutes = millis % HOUR / MINUTE;
        long seconds = millis % MINUTE / SECOND;
        StringBuilder result = new StringBuilder();
        if (days > 0L) {
            result.append(this.part("duration.days", "{days}", days));
        }
        if (hours > 0L) {
            result.append(this.part("duration.hours", "{hours}", hours));
        }
        if (minutes > 0L) {
            result.append(this.part("duration.minutes", "{minutes}", minutes));
        }
        if (seconds > 0L && days == 0L) {
            result.append(this.part("duration.seconds", "{seconds}", seconds));
        }
        return result.isEmpty()
                ? this.messages.raw("duration.less-than-second", "< 1 秒")
                : result.toString().trim();
    }

    /** Formats the time left until {@code expiresAt}; {@code null} means permanent. */
    public String remaining(Instant expiresAt) {
        if (expiresAt == null) {
            return this.messages.raw("duration.permanent", "永久");
        }
        long remaining = expiresAt.toEpochMilli() - Instant.now().toEpochMilli();
        if (remaining <= 0L) {
            return this.messages.raw("duration.expired", "已过期");
        }
        return this.format(remaining);
    }

    /** Formats a full date using the configured pattern and zone. */
    public String date(Instant instant) {
        if (instant == null) {
            return this.messages.raw("date.never", "从不");
        }
        return this.formatter().format(instant);
    }

    /** Formats a date in the vanilla ban-screen layout. */
    public String banDate(Instant instant) {
        if (instant == null) {
            return "";
        }
        DateTimeFormatter formatter = this.formatter("date.ban-format", "yyyy-MM-dd 'at' HH:mm:ss z");
        return formatter.format(instant);
    }

    /** Formats a component-friendly date line. */
    public Component dateComponent(Instant instant) {
        return Component.text(this.date(instant));
    }

    private String part(String path, String token, long value) {
        return this.messages.raw(path, token + " ").replace(token, Long.toString(value));
    }

    private DateTimeFormatter formatter() {
        return this.formatter("date.format", "yyyy-MM-dd HH:mm");
    }

    private DateTimeFormatter formatter(String path, String fallback) {
        String pattern = this.messages.raw(path, fallback);
        try {
            return DateTimeFormatter.ofPattern(pattern, Locale.SIMPLIFIED_CHINESE).withZone(this.zone());
        } catch (IllegalArgumentException invalidPattern) {
            return DateTimeFormatter.ofPattern(fallback, Locale.SIMPLIFIED_CHINESE).withZone(this.zone());
        }
    }

    private ZoneId zone() {
        String configured = this.messages.raw("date.zone", "").trim();
        if (configured.isEmpty()) {
            return ZoneId.systemDefault();
        }
        try {
            return ZoneId.of(configured);
        } catch (RuntimeException invalidZone) {
            return ZoneId.systemDefault();
        }
    }

    /** Convenience for logs that want a plain duration such as {@code 90分钟}. */
    public String shortRemaining(Instant expiresAt) {
        if (expiresAt == null) {
            return this.messages.raw("duration.permanent", "永久");
        }
        Duration duration = Duration.between(Instant.now(), expiresAt);
        return this.format(Math.max(0L, duration.toMillis()));
    }
}