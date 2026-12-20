package me.simpmc.simpmcpunish.commands;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import me.simpmc.simpmcpunish.database.SortOrder;
import me.simpmc.simpmcpunish.model.PunishmentType;
import org.junit.jupiter.api.Test;

class BanListQueryTest {

    @Test
    void noArgumentsUseTheDefaults() {
        BanListQuery query = BanListQuery.parse().orElseThrow();

        assertEquals(1, query.page());
        assertEquals(BanListQuery.BAN_TYPES, query.types());
        assertEquals(SortOrder.NEWEST_FIRST, query.order());
        assertTrue(query.isDefaultTypeFilter());
    }

    @Test
    void parsesTheOptionalPage() {
        assertEquals(2, BanListQuery.parse("2").orElseThrow().page());
        assertEquals(17, BanListQuery.parse(" 17 ").orElseThrow().page());
    }

    @Test
    void parsesAnExplicitTypeFilter() {
        BanListQuery query = BanListQuery.parse("type:BAN,TEMPBAN").orElseThrow();

        assertEquals(Set.of(PunishmentType.BAN, PunishmentType.TEMPBAN), query.types());
        assertEquals(List.of(PunishmentType.BAN, PunishmentType.TEMPBAN), query.orderedTypes());
        assertFalse(query.isDefaultTypeFilter());
    }

    @Test
    void parsesTheSortOrder() {
        assertEquals(SortOrder.OLDEST_FIRST, BanListQuery.parse("order:oldest").orElseThrow().order());
        assertEquals(SortOrder.NEWEST_FIRST, BanListQuery.parse("order:newest").orElseThrow().order());
        assertEquals(SortOrder.OLDEST_FIRST, BanListQuery.parse("order:OLDEST_FIRST").orElseThrow().order());
    }

    @Test
    void acceptsTokensInAnyOrder() {
        BanListQuery query = BanListQuery.parse("order:oldest", "2", "type:BANIP").orElseThrow();

        assertEquals(2, query.page());
        assertEquals(Set.of(PunishmentType.BANIP), query.types());
        assertEquals(SortOrder.OLDEST_FIRST, query.order());
    }

    @Test
    void mergesRepeatedTypeTokens() {
        BanListQuery query = BanListQuery.parse("type:BAN", "type:TEMPBANIP").orElseThrow();

        assertEquals(Set.of(PunishmentType.BAN, PunishmentType.TEMPBANIP), query.types());
    }

    @Test
    void rejectsUnknownTypesAndNonBanTypes() {
        assertEquals(Optional.empty(), BanListQuery.parse("type:NOT_A_TYPE"));
        assertEquals(Optional.empty(), BanListQuery.parse("type:MUTE"), "MUTE is not a ban type");
        assertEquals(Optional.empty(), BanListQuery.parse("type:KICK"));
        assertEquals(Optional.empty(), BanListQuery.parse("type:"));
        assertEquals(Optional.empty(), BanListQuery.parse("type:BAN,"));
        assertEquals(Optional.empty(), BanListQuery.parse("type:,BAN"));
    }

    @Test
    void rejectsInvalidSortOrders() {
        assertEquals(Optional.empty(), BanListQuery.parse("order:"));
        assertEquals(Optional.empty(), BanListQuery.parse("order:sideways"));
    }

    @Test
    void rejectsInvalidPages() {
        assertEquals(Optional.empty(), BanListQuery.parse("0"));
        assertEquals(Optional.empty(), BanListQuery.parse("-1"));
        assertEquals(Optional.empty(), BanListQuery.parse("abc"));
        assertEquals(Optional.empty(), BanListQuery.parse("2", "3"), "two page numbers are ambiguous");
    }

    @Test
    void rejectsUnknownTokens() {
        assertEquals(Optional.empty(), BanListQuery.parse("filter:BAN"));
        assertEquals(Optional.empty(), BanListQuery.parse("type:BAN", "garbage"));
    }
}