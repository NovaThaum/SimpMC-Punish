package me.simpmc.simpmcpunish.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class TimeUtilTest {
    private static final long SECOND = 1000L;
    private static final long MINUTE = 60L * SECOND;
    private static final long HOUR = 60L * MINUTE;
    private static final long DAY = 24L * HOUR;

    @Test
    void parsesSingleUnits() {
        assertEquals(30L * SECOND, TimeUtil.parseDurationMillis("30s"));
        assertEquals(30L * MINUTE, TimeUtil.parseDurationMillis("30m"));
        assertEquals(6L * HOUR, TimeUtil.parseDurationMillis("6h"));
        assertEquals(7L * DAY, TimeUtil.parseDurationMillis("7d"));
        assertEquals(14L * DAY, TimeUtil.parseDurationMillis("2w"));
        assertEquals(30L * DAY, TimeUtil.parseDurationMillis("1M"));
        assertEquals(365L * DAY, TimeUtil.parseDurationMillis("1y"));
    }

    @Test
    void parsesConcatenatedUnits() {
        assertEquals(HOUR + 30L * MINUTE, TimeUtil.parseDurationMillis("1h30m"));
        assertEquals(DAY + 2L * HOUR + 30L * MINUTE, TimeUtil.parseDurationMillis("1d2h30m"));
    }

    @Test
    void trimsWhitespace() {
        assertEquals(5L * MINUTE, TimeUtil.parseDurationMillis("  5m  "));
    }

    @Test
    void rejectsPartialMatches() {
        assertEquals(TimeUtil.INVALID, TimeUtil.parseDurationMillis("1hgarbage"));
        assertEquals(TimeUtil.INVALID, TimeUtil.parseDurationMillis("garbage1h"));
        assertEquals(TimeUtil.INVALID, TimeUtil.parseDurationMillis("1h 30m"));
    }

    @Test
    void rejectsBlankAndZero() {
        assertEquals(TimeUtil.INVALID, TimeUtil.parseDurationMillis(null));
        assertEquals(TimeUtil.INVALID, TimeUtil.parseDurationMillis(""));
        assertEquals(TimeUtil.INVALID, TimeUtil.parseDurationMillis("   "));
        assertEquals(TimeUtil.INVALID, TimeUtil.parseDurationMillis("0s"));
        assertEquals(TimeUtil.INVALID, TimeUtil.parseDurationMillis("60"));
    }

    @Test
    void recognisesPermanentTokens() {
        assertTrue(TimeUtil.isPermanent("permanent"));
        assertTrue(TimeUtil.isPermanent("PERM"));
        assertTrue(TimeUtil.isPermanent("-1"));
        assertTrue(TimeUtil.isPermanent("永久"));
        assertFalse(TimeUtil.isPermanent("1d"));
        assertEquals(TimeUtil.INVALID, TimeUtil.parseDurationMillis("permanent"));
        assertEquals(TimeUtil.INVALID, TimeUtil.parseDurationMillis("永久"));
    }

    @Test
    void rejectsUnsupportedUnits() {
        assertEquals(TimeUtil.INVALID, TimeUtil.parseDurationMillis("1H"));
        assertEquals(TimeUtil.INVALID, TimeUtil.parseDurationMillis("1x"));
        assertEquals(TimeUtil.INVALID, TimeUtil.parseDurationMillis("1.5h"));
    }

    @Test
    void neverThrowsOnHugeOrOverflowingInput() {
        assertEquals(TimeUtil.INVALID, TimeUtil.parseDurationMillis("9223372036854775808d"));
        assertEquals(TimeUtil.INVALID, TimeUtil.parseDurationMillis("999999999999y"));
        assertEquals(TimeUtil.INVALID, TimeUtil.parseDurationMillis("999999999d"));
    }

    @Test
    void capsAtHundredYears() {
        long max = Duration.ofDays(365L * 100L).toMillis();
        assertEquals(max, TimeUtil.parseDurationMillis("100y"));
        assertEquals(TimeUtil.INVALID, TimeUtil.parseDurationMillis("101y"));
    }

    @Test
    void expiryHelpersMatchParsedDuration() {
        long millis = TimeUtil.parseDurationMillis("10m");
        assertTrue(millis > 0L);
        assertTrue(TimeUtil.getExpiryInstant(millis).isAfter(java.time.Instant.now()));
        assertTrue(TimeUtil.parseExpiry("10m").isPresent());
        assertTrue(TimeUtil.parseExpiry("permanent").isEmpty());
        assertTrue(TimeUtil.parseExpiry("bad").isEmpty());
    }
}