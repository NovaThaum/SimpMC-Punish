package me.simpmc.simpmcpunish.commands;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import me.simpmc.simpmcpunish.commands.PunishmentGuards.Status;
import me.simpmc.simpmcpunish.commands.PunishmentGuards.TargetCheck;
import me.simpmc.simpmcpunish.commands.PunishmentGuards.TargetSnapshot;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for the target resolution rules. Only the pure
 * {@link PunishmentGuards#evaluate(TargetSnapshot, boolean)} seam is exercised, so
 * no Bukkit server is required.
 */
class PunishmentGuardsTest {
    private static final UUID TARGET = UUID.fromString("11111111-2222-3333-4444-555555555555");

    private static TargetSnapshot snapshot(boolean online, boolean playedBefore, boolean bypassProtected) {
        return new TargetSnapshot(TARGET, "Target", online, playedBefore, bypassProtected);
    }

    @Test
    void unknownPlayersAreRejected() {
        TargetCheck unknown = PunishmentGuards.evaluate(snapshot(false, false, false), true);
        assertEquals(Status.UNKNOWN_PLAYER, unknown.status());
        assertEquals("errors.player-not-found", unknown.errorKey());
        assertFalse(unknown.ok());
    }

    @Test
    void missingSnapshotIsTreatedAsUnknownPlayer() {
        TargetCheck nullSnapshot = PunishmentGuards.evaluate(null, true);
        assertEquals(Status.UNKNOWN_PLAYER, nullSnapshot.status());
        assertNull(nullSnapshot.uuid());

        TargetSnapshot noUuid = new TargetSnapshot(null, "Target", true, true, false);
        assertEquals(Status.UNKNOWN_PLAYER, PunishmentGuards.evaluate(noUuid, true).status());
    }

    @Test
    void knownPlayersAreAllowed() {
        TargetCheck online = PunishmentGuards.evaluate(snapshot(true, true, false), true);
        assertTrue(online.ok());
        assertEquals(Status.OK, online.status());
        assertEquals("", online.errorKey());
        assertEquals(TARGET, online.uuid());
        assertTrue(online.online());

        TargetCheck offlineButSeen = PunishmentGuards.evaluate(snapshot(false, true, false), true);
        assertTrue(offlineButSeen.ok());
    }

    @Test
    void bypassProtectionIsOnlyEnforcedWhenRequested() {
        TargetCheck punished = PunishmentGuards.evaluate(snapshot(true, true, true), true);
        assertEquals(Status.BYPASS_PROTECTED, punished.status());
        assertEquals("errors.cannot-punish", punished.errorKey());
        assertFalse(punished.ok());

        // Lifting a punishment or reading history must still work for bypass players.
        TargetCheck lifted = PunishmentGuards.evaluate(snapshot(true, true, true), false);
        assertTrue(lifted.ok());
        assertEquals(Status.OK, lifted.status());
    }

    @Test
    void unknownPlayerWinsOverBypassProtection() {
        TargetCheck check = PunishmentGuards.evaluate(snapshot(false, false, true), true);
        assertEquals(Status.UNKNOWN_PLAYER, check.status());
    }

    @Test
    void reasonsAreTrimmedAndCapped() {
        assertEquals("bad behaviour", PunishmentGuards.trimReason("  bad behaviour  "));
        assertNull(PunishmentGuards.trimReason(null));

        String longReason = "x".repeat(PunishmentGuards.MAX_REASON_LENGTH + 50);
        String capped = PunishmentGuards.trimReason(longReason);
        assertEquals(PunishmentGuards.MAX_REASON_LENGTH, capped.length());
        assertEquals(200, PunishmentGuards.MAX_REASON_LENGTH);
    }
}