package me.simpmc.simpmcpunish.database;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import me.simpmc.simpmcpunish.model.Punishment;
import me.simpmc.simpmcpunish.model.PunishmentType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class PunishmentDAOWriteIntegrationTest extends SqliteTestSupport {
    private static final Instant NOW = Instant.now();

    @BeforeEach
    void setUp() throws Exception {
        this.openDatabase();
    }

    @AfterEach
    void tearDown() throws Exception {
        this.closeDatabase();
    }

    @Test
    void insertStoresLowerCasedNameAndGeneratedId() throws Exception {
        UUID target = UUID.randomUUID();
        int id = this.insert(playerPunishment(target, "TestPlayer", PunishmentType.BAN, NOW, null));

        assertTrue(id > 0, "generated id must be positive");
        assertEquals("TestPlayer", this.textColumn(id, "target_name"));
        assertEquals("testplayer", this.textColumn(id, "target_name_lower"));
        assertTrue(this.active(id));
    }

    @Test
    void deactivateOnlyTouchesActiveRowsOfTheGivenTypes() throws Exception {
        UUID target = UUID.randomUUID();
        int banId = this.insert(playerPunishment(target, "Alice", PunishmentType.BAN, NOW, null));
        int muteId = this.insert(playerPunishment(target, "Alice", PunishmentType.MUTE, NOW, null));

        int removed = this.dao.deactivate(target, STAFF_UUID, "Staff", "appeal accepted",
                PunishmentType.BAN).join();

        assertEquals(1, removed);
        assertFalse(this.active(banId));
        assertTrue(this.active(muteId), "a MUTE row must not be deactivated by a BAN call");
        assertEquals(STAFF_UUID.toString(), this.textColumn(banId, "removed_by_uuid"));
        assertEquals("Staff", this.textColumn(banId, "removed_by_name"));
        assertEquals("appeal accepted", this.textColumn(banId, "remove_reason"));
        assertNotNull(this.numericColumn(banId, "removed_at"));
    }

    @Test
    void deactivateIsIdempotent() {
        UUID target = UUID.randomUUID();
        this.insert(playerPunishment(target, "Alice", PunishmentType.BAN, NOW, null));

        assertEquals(1, this.dao.deactivate(target, STAFF_UUID, "Staff", "first",
                PunishmentType.BAN).join());
        assertEquals(0, this.dao.deactivate(target, STAFF_UUID, "Staff", "second",
                PunishmentType.BAN).join());
    }

    @Test
    void deactivateIpNormalizesTheAddressAndRespectsTypes() throws Exception {
        UUID target = UUID.randomUUID();
        int ipBanId = this.insert(ipPunishment(target, "Alice", "192.0.2.1", PunishmentType.BANIP, NOW, null));
        int otherIpBanId = this.insert(ipPunishment(target, "Alice", "192.0.2.2", PunishmentType.BANIP, NOW, null));
        int ipMuteId = this.insert(ipPunishment(target, "Alice", "192.0.2.1", PunishmentType.MUTEIP, NOW, null));

        int removed = this.dao.deactivateIp("::FFFF:192.0.2.1", STAFF_UUID, "Staff", "appeal",
                PunishmentType.BANIP).join();

        assertEquals(1, removed);
        assertFalse(this.active(ipBanId));
        assertTrue(this.active(otherIpBanId), "only the matching IP may be deactivated");
        assertTrue(this.active(ipMuteId), "only the requested types may be deactivated");
        assertEquals("appeal", this.textColumn(ipBanId, "remove_reason"));
    }

    @Test
    void pruneInactiveDeletesOnlyOldRemovedRows() throws Exception {
        Instant cutoff = NOW.minus(Duration.ofDays(10));

        UUID oldTarget = UUID.randomUUID();
        int oldRemoved = this.insert(playerPunishment(oldTarget, "Old", PunishmentType.BAN, NOW, null));
        this.dao.deactivate(oldTarget, STAFF_UUID, "Staff", "old", PunishmentType.BAN).join();
        this.setRemovedAt(oldRemoved, cutoff.minus(Duration.ofDays(1)));

        int stillActive = this.insert(playerPunishment(UUID.randomUUID(), "Active", PunishmentType.BAN, NOW, null));

        Punishment neverRemoved = playerPunishment(UUID.randomUUID(), "NeverRemoved", PunishmentType.BAN, NOW, null)
                .withActive(false);
        int notRemovedId = this.insert(neverRemoved);

        UUID recentTarget = UUID.randomUUID();
        int recentlyRemoved = this.insert(playerPunishment(recentTarget, "Recent", PunishmentType.BAN, NOW, null));
        this.dao.deactivate(recentTarget, STAFF_UUID, "Staff", "recent", PunishmentType.BAN).join();
        this.setRemovedAt(recentlyRemoved, cutoff.plus(Duration.ofDays(1)));

        assertEquals(1, this.dao.pruneInactive(cutoff, 10).join());

        assertFalse(this.rowExists(oldRemoved));
        assertTrue(this.rowExists(stillActive));
        assertTrue(this.rowExists(notRemovedId));
        assertTrue(this.rowExists(recentlyRemoved));
    }

    @Test
    void pruneInactiveRespectsTheBatchLimit() throws Exception {
        Instant cutoff = NOW.minus(Duration.ofDays(10));
        for (int index = 0; index < 3; ++index) {
            UUID target = UUID.randomUUID();
            int id = this.insert(playerPunishment(target, "Old" + index, PunishmentType.BAN, NOW, null));
            this.dao.deactivate(target, STAFF_UUID, "Staff", "old", PunishmentType.BAN).join();
            this.setRemovedAt(id, cutoff.minus(Duration.ofDays(1)));
        }

        assertEquals(2, this.dao.pruneInactive(cutoff, 2).join());
        assertEquals(1, this.countRows("punishments"));
        assertEquals(1, this.dao.pruneInactive(cutoff, 2).join());
        assertEquals(0, this.countRows("punishments"));
    }

    @Test
    void expiredRecordsAreNeverPruned() throws Exception {
        int expired = this.insert(playerPunishment(UUID.randomUUID(), "Expired", PunishmentType.TEMPBAN,
                NOW.minus(Duration.ofHours(2)), NOW.minus(Duration.ofHours(1))));
        this.dao.cleanupExpired().join();

        // A cutoff far in the future would delete any prunable row.
        Instant cutoff = NOW.plus(Duration.ofDays(3650));
        assertEquals(0, this.dao.pruneInactive(cutoff, 10).join());
        assertTrue(this.rowExists(expired), "an expired ban record must be retained forever");
        assertFalse(this.active(expired));
        assertEquals(Punishment.SYSTEM_EXPIRED_REASON, this.textColumn(expired, "remove_reason"));

        // Staff removals are still retention candidates.
        UUID target = UUID.randomUUID();
        int manuallyRemoved = this.insert(playerPunishment(target, "Manual", PunishmentType.BAN, NOW, null));
        this.dao.deactivate(target, STAFF_UUID, "Staff", "manual", PunishmentType.BAN).join();
        this.setRemovedAt(manuallyRemoved, NOW.minus(Duration.ofDays(1)));

        assertEquals(1, this.dao.pruneInactive(cutoff, 10).join());
        assertTrue(this.rowExists(expired), "retention must never remove the expired record");
        assertFalse(this.rowExists(manuallyRemoved));
    }

    @Test
    void cleanupExpiredFlipsOnlyExpiredActiveRowsAndReturnsTheCount() throws Exception {
        int expired = this.insert(playerPunishment(UUID.randomUUID(), "Expired", PunishmentType.TEMPBAN,
                NOW.minus(Duration.ofHours(2)), NOW.minus(Duration.ofHours(1))));
        int permanent = this.insert(playerPunishment(UUID.randomUUID(), "Permanent", PunishmentType.BAN, NOW, null));
        int future = this.insert(playerPunishment(UUID.randomUUID(), "Future", PunishmentType.TEMPBAN,
                NOW, NOW.plus(Duration.ofHours(1))));

        assertEquals(1, this.dao.cleanupExpired().join());

        assertFalse(this.active(expired));
        assertEquals(Punishment.SYSTEM_EXPIRED_REASON, this.textColumn(expired, "remove_reason"));
        assertNull(this.textColumn(expired, "removed_by_name"));
        assertNotNull(this.numericColumn(expired, "removed_at"));
        assertTrue(this.active(permanent));
        assertTrue(this.active(future));
        assertEquals(0, this.dao.cleanupExpired().join(), "second run must not update anything");
    }

    @Test
    void savePlayerIpUpsertsAndNormalizesTheAddress() throws Exception {
        UUID uuid = UUID.randomUUID();
        this.dao.savePlayerIp(uuid, "OldName", "::FFFF:192.0.2.1").join();
        this.dao.savePlayerIp(uuid, "NewName", "2001:DB8::1").join();

        assertEquals(1, this.countRows("player_ips"), "player_ips must be upserted, not duplicated");
        assertEquals("NewName", this.playerIpName(uuid));
        assertEquals(Optional.of("2001:db8::1"), this.dao.getPlayerIp(uuid).join());
    }
}
