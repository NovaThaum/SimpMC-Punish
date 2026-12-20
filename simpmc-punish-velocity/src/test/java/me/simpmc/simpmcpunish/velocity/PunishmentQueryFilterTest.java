package me.simpmc.simpmcpunish.velocity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class PunishmentQueryFilterTest {
    @Test
    void emptyParametersUseDefaults() {
        PunishmentQueryFilter filter = PunishmentQueryFilter.parse(Map.of(), PunishmentQueryFilter.DEFAULT_RECENT_LIMIT);

        assertNull(filter.query());
        assertNull(filter.ip());
        assertEquals(PunishmentQueryFilter.Status.ANY, filter.status());
        assertTrue(filter.types().isEmpty());
        assertEquals(0L, filter.beforeId());
        assertEquals(PunishmentQueryFilter.DEFAULT_RECENT_LIMIT, filter.limit());
        assertFalse(filter.hasCriteria());
        assertFalse(filter.hasSearchText());
    }

    @Test
    void validParametersAreParsed() {
        PunishmentQueryFilter filter = PunishmentQueryFilter.parse(Map.of(
                "query", "  Steve  ",
                "ip", "192.0.2.10",
                "status", "ACTIVE",
                "type", "TEMPBAN,BANIP,ban",
                "beforeId", "500",
                "limit", "25"), PunishmentQueryFilter.DEFAULT_SEARCH_LIMIT);

        assertEquals("Steve", filter.query());
        assertEquals("192.0.2.10", filter.ip());
        assertEquals(PunishmentQueryFilter.Status.ACTIVE, filter.status());
        assertEquals(Set.of(PunishmentKind.BAN, PunishmentKind.TEMPBAN, PunishmentKind.BANIP), filter.types());
        assertEquals(500L, filter.beforeId());
        assertEquals(25, filter.limit());
        assertTrue(filter.hasCriteria());
        assertTrue(filter.hasSearchText());
    }

    @Test
    void statusOnlyFilterIsStillAValidCriterion() {
        PunishmentQueryFilter filter = PunishmentQueryFilter.parse(Map.of("status", "removed"),
                PunishmentQueryFilter.DEFAULT_SEARCH_LIMIT);

        assertTrue(filter.hasCriteria());
        assertFalse(filter.hasSearchText());
        assertEquals(PunishmentQueryFilter.Status.REMOVED, filter.status());
    }

    @Test
    void invalidLimitsAreRejected() {
        for (String invalid : List.of("0", "-1", "101", "9999", "abc", "1.5")) {
            assertThrows(IllegalArgumentException.class,
                    () -> PunishmentQueryFilter.parse(Map.of("limit", invalid), 30),
                    () -> "limit 应被拒绝: " + invalid);
        }
    }

    @Test
    void invalidBeforeIdIsRejected() {
        for (String invalid : List.of("0", "-5", "abc", "1.5")) {
            assertThrows(IllegalArgumentException.class,
                    () -> PunishmentQueryFilter.parse(Map.of("beforeId", invalid), 30),
                    () -> "beforeId 应被拒绝: " + invalid);
        }
    }

    @Test
    void invalidStatusIsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> PunishmentQueryFilter.parse(Map.of("status", "deleted"), 30));
    }

    @Test
    void invalidTypeIsRejected() {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> PunishmentQueryFilter.parse(Map.of("type", "BAN,NOT_A_TYPE"), 30));
        assertTrue(error.getMessage().contains("NOT_A_TYPE"));
    }

    @Test
    void oversizedSearchTextIsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> PunishmentQueryFilter.parse(Map.of("query", "a".repeat(65)), 30));
        assertThrows(IllegalArgumentException.class,
                () -> PunishmentQueryFilter.parse(Map.of("ip", "1".repeat(65)), 30));
    }

    @Test
    void withLimitKeepsEveryOtherFilter() {
        PunishmentQueryFilter filter = new PunishmentQueryFilter("Steve", "192.0.2.1",
                PunishmentQueryFilter.Status.EXPIRED, Set.of(PunishmentKind.MUTE), 7L, 10);
        PunishmentQueryFilter raised = filter.withLimit(5000);

        // 构造器会把 limit 收敛回 1..100（导出上限由 SQL 层单独控制）。
        assertEquals(100, raised.limit());
        assertEquals("Steve", raised.query());
        assertEquals("192.0.2.1", raised.ip());
        assertEquals(PunishmentQueryFilter.Status.EXPIRED, raised.status());
        assertEquals(Set.of(PunishmentKind.MUTE), raised.types());
        assertEquals(7L, raised.beforeId());
    }
}