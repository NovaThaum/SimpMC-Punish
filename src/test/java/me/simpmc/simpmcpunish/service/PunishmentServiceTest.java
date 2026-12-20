package me.simpmc.simpmcpunish.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import me.simpmc.simpmcpunish.cache.CacheManager;
import me.simpmc.simpmcpunish.model.Punishment;
import me.simpmc.simpmcpunish.model.PunishmentType;
import me.simpmc.simpmcpunish.util.AuditSink;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Business-logic tests for {@link PunishmentService} against a hand-written
 * repository fake and a recording notifier.
 */
class PunishmentServiceTest {
    private static final UUID STAFF = UUID.fromString("00000000-0000-0000-0000-0000000000aa");
    private static final String STAFF_NAME = "Staff";

    private FakePunishmentRepository repository;
    private RecordingNotifier notifier;
    private CacheManager cache;
    private RecordingAuditSink audit;
    private PunishmentService service;

    @BeforeEach
    void setUp() {
        this.repository = new FakePunishmentRepository();
        this.notifier = new RecordingNotifier();
        this.cache = new CacheManager(10, 5, 5, 15, 100);
        this.audit = new RecordingAuditSink();
        this.service = new PunishmentService(this.repository, this.cache, new PlayerLockRegistry(), this.notifier,
                (path, fallback) -> fallback, this.audit);
    }

    // ------------------------------------------------------------------
    // Creation and dedupe
    // ------------------------------------------------------------------

    @Test
    void banCreatesCachesAndNotifies() {
        UUID target = UUID.randomUUID();

        PunishResult result = this.service.ban(target, "Alice", STAFF, STAFF_NAME, "hack").join();

        assertTrue(result.created());
        assertFalse(result.isDuplicate());
        assertTrue(result.punishment().id() > 0);
        assertEquals(1, this.repository.inserted.size());
        Punishment inserted = this.repository.inserted.get(0);
        assertEquals(PunishmentType.BAN, inserted.type());
        assertEquals("hack", inserted.reason());
        assertEquals(Optional.of(result.punishment()), this.cache.getActiveBan(target));
        assertEquals(List.of(result.punishment()), this.notifier.created);
    }

    @Test
    void duplicateBanReusesTheActivePunishmentWithoutInserting() {
        UUID target = UUID.randomUUID();
        Punishment existing = newPunishment(target, PunishmentType.BAN, null);
        this.repository.activeBans.put(target, Optional.of(existing));

        PunishResult result = this.service.ban(target, "Alice", STAFF, STAFF_NAME, "hack").join();

        assertFalse(result.created());
        assertTrue(result.isDuplicate());
        assertSame(existing, result.punishment());
        assertTrue(this.repository.inserted.isEmpty(), "an already active ban must not be inserted again");
        assertTrue(this.notifier.created.isEmpty(), "a reused punishment must not notify again");
    }

    @Test
    void duplicateMuteReusesTheActivePunishment() {
        UUID target = UUID.randomUUID();
        Punishment existing = newPunishment(target, PunishmentType.MUTE, null);
        this.repository.activeMutes.put(target, Optional.of(existing));

        PunishResult result = this.service.mute(target, "Alice", STAFF, STAFF_NAME, "spam").join();

        assertFalse(result.created());
        assertSame(existing, result.punishment());
        assertTrue(this.repository.inserted.isEmpty());
    }

    @Test
    void emptyReasonFallsBackToTheConfiguredDefault() {
        Punishment result = this.service.ban(UUID.randomUUID(), "Alice", STAFF, STAFF_NAME, "  ")
                .join().punishment();

        assertEquals("未填写原因", result.reason());
    }

    @Test
    void mutePrimesTheMuteCacheAndNotifies() {
        UUID target = UUID.randomUUID();

        PunishResult result = this.service.mute(target, "Alice", STAFF, STAFF_NAME, "spam").join();

        assertTrue(result.created());
        assertEquals(Optional.of(result.punishment()), this.cache.getActiveMute(target));
        assertEquals(List.of(result.punishment()), this.notifier.muted);
        assertTrue(this.notifier.created.isEmpty());
    }

    @Test
    void warningsAreNotDeduplicated() {
        UUID target = UUID.randomUUID();

        this.service.warn(target, "Alice", STAFF, STAFF_NAME, "first").join();
        PunishResult second = this.service.warn(target, "Alice", STAFF, STAFF_NAME, "second").join();

        assertTrue(second.created(), "warnings are additive and must never reuse an existing row");
        assertEquals(2, this.repository.inserted.size());
        assertEquals(2, this.notifier.warned.size());
    }

    @Test
    void banIpInsertsBothRowsAndPrimesTheUuidCache() {
        UUID target = UUID.randomUUID();

        PunishResult result = this.service.banIp(target, "Alice", "::FFFF:192.0.2.1", STAFF, STAFF_NAME, "hack")
                .join();

        assertTrue(result.created());
        assertEquals(1, this.repository.insertedPairs.size());
        List<Punishment> pair = this.repository.insertedPairs.get(0);
        assertEquals(PunishmentType.BAN, pair.get(0).type());
        assertEquals(PunishmentType.BANIP, pair.get(1).type());
        assertEquals("192.0.2.1", pair.get(1).targetIp());
        assertNotNull(this.cache.getActiveBan(target));
    }

    @Test
    void executeConfiguredPunishmentReturnsATypedResult() {
        PunishResult result = this.service.executeConfiguredPunishment(UUID.randomUUID(), "Alice", STAFF,
                STAFF_NAME, PunishmentType.TEMPBAN, 60_000L, "reason", "custom:ban").join();

        assertTrue(result.created());
        assertEquals(PunishmentType.TEMPBAN, result.punishment().type());
        assertNotNull(result.punishment().expiresAt());
        assertEquals("custom:ban", this.repository.inserted.get(0).sourceCommand());
    }

    @Test
    void executeConfiguredPunishmentRejectsIpTypes() {
        CompletionException failure = assertThrows(CompletionException.class,
                () -> this.service.executeConfiguredPunishment(UUID.randomUUID(), "Alice", STAFF, STAFF_NAME,
                        PunishmentType.BANIP, -1L, "reason", "custom:banip").join());

        assertInstanceOf(IllegalArgumentException.class, failure.getCause());
        assertTrue(this.repository.inserted.isEmpty());
    }

    @Test
    void kickRejectsOfflineTargets() throws Exception {
        this.notifier.online = false;

        ExecutionException failure = assertThrows(ExecutionException.class,
                () -> this.service.kick(UUID.randomUUID(), "Alice", STAFF, STAFF_NAME, "bye").get());

        assertInstanceOf(PlayerOfflineException.class, failure.getCause());
        assertTrue(this.repository.inserted.isEmpty());
    }

    @Test
    void kickStoresAnInactiveRowAndNotifies() {
        PunishResult result = this.service.kick(UUID.randomUUID(), "Alice", STAFF, STAFF_NAME, "bye").join();

        assertTrue(result.created());
        Punishment inserted = this.repository.inserted.get(0);
        assertEquals(PunishmentType.KICK, inserted.type());
        assertFalse(inserted.active());
        assertEquals(STAFF, inserted.removedByUuid());
        assertEquals(STAFF_NAME, inserted.removedByName());
        assertEquals("已执行踢出", inserted.removeReason());
        assertEquals(List.of(result.punishment()), this.notifier.kicked);
    }

    // ------------------------------------------------------------------
    // Lifting
    // ------------------------------------------------------------------

    @Test
    void unbanLiftsAllFourBanTypesAndInvalidatesBothCaches() {
        UUID target = UUID.randomUUID();
        Punishment ban = newPunishment(target, PunishmentType.BAN, null);
        this.cache.putBan(target, Optional.of(ban));
        this.cache.putIpBan("192.0.2.1", Optional.of(ban));
        this.repository.defaultDeactivateResult = 1;

        assertTrue(this.service.unban(target, STAFF, STAFF_NAME, null).join());

        assertEquals(1, this.repository.deactivations.size());
        FakePunishmentRepository.Deactivation call = this.repository.deactivations.get(0);
        assertEquals(target, call.targetUuid());
        assertEquals(List.of(PunishmentType.BAN, PunishmentType.TEMPBAN, PunishmentType.BANIP,
                PunishmentType.TEMPBANIP), call.types());
        assertEquals("已解除封禁", call.reason());
        assertNull(this.cache.getActiveBan(target));
        assertNull(this.cache.getActiveIpBan("192.0.2.1"));
    }

    @Test
    void unbanKeepsCachesWhenNothingWasLifted() {
        UUID target = UUID.randomUUID();
        this.cache.putBan(target, Optional.of(newPunishment(target, PunishmentType.BAN, null)));
        this.repository.defaultDeactivateResult = 0;

        assertFalse(this.service.unban(target, STAFF, STAFF_NAME, "appeal").join());

        assertNotNull(this.cache.getActiveBan(target));
        assertEquals("appeal", this.repository.deactivations.get(0).reason());
    }

    @Test
    void unmuteLiftsUuidAndPairedIpMuteTypes() {
        UUID target = UUID.randomUUID();
        Punishment mute = newPunishment(target, PunishmentType.MUTE, null);
        this.cache.putMute(target, Optional.of(mute));
        this.cache.putIpMute("192.0.2.1", Optional.of(mute));
        this.repository.defaultDeactivateResult = 1;

        assertTrue(this.service.unmute(target, STAFF, STAFF_NAME, null).join());

        assertEquals(List.of(PunishmentType.MUTE, PunishmentType.TEMPMUTE, PunishmentType.MUTEIP,
                PunishmentType.TEMPMUTEIP), this.repository.deactivations.get(0).types());
        assertEquals("已解除禁言", this.repository.deactivations.get(0).reason());
        assertNull(this.cache.getActiveMute(target));
        assertNull(this.cache.getActiveIpMute("192.0.2.1"));
    }

    @Test
    void unbanIpOnlyLiftsIpBanRows() {
        UUID target = UUID.randomUUID();
        this.cache.putIpBan("192.0.2.1", Optional.of(newPunishment(target, PunishmentType.BANIP, "192.0.2.1")));
        this.repository.deactivateIpResult = 1;

        assertTrue(this.service.unbanIp(target, "192.0.2.1", STAFF, STAFF_NAME, null).join());

        assertTrue(this.repository.deactivations.isEmpty(), "the UUID ban must be left to /unban");
        assertEquals(1, this.repository.ipDeactivations.size());
        assertEquals(List.of(PunishmentType.BANIP, PunishmentType.TEMPBANIP),
                this.repository.ipDeactivations.get(0).types());
        assertNull(this.cache.getActiveIpBan("192.0.2.1"));
    }

    @Test
    void unmuteIpOnlyLiftsIpMuteRows() {
        this.repository.deactivateIpResult = 1;

        assertTrue(this.service.unmuteIp(UUID.randomUUID(), "192.0.2.1", STAFF, STAFF_NAME, null).join());

        assertEquals(List.of(PunishmentType.MUTEIP, PunishmentType.TEMPMUTEIP),
                this.repository.ipDeactivations.get(0).types());
        assertEquals("已解除 IP 禁言", this.repository.ipDeactivations.get(0).reason());
    }

    @Test
    void clearWarningsLiftsOnlyWarningTypes() {
        this.repository.defaultDeactivateResult = 2;

        assertEquals(2, this.service.clearWarnings(UUID.randomUUID(), STAFF, STAFF_NAME, null).join());

        assertEquals(List.of(PunishmentType.WARN, PunishmentType.TEMPWARN),
                this.repository.deactivations.get(0).types());
        assertEquals("已清除警告", this.repository.deactivations.get(0).reason());
    }

    @Test
    void unbanByNameFallsBackOnlyWhenTheUuidPathFoundNothing() {
        UUID primary = UUID.randomUUID();
        UUID resolved = UUID.randomUUID();
        this.repository.deactivateResults.put(primary, 0);
        this.repository.deactivateResults.put(resolved, 1);
        this.repository.nameLookup = Optional.of(resolved);

        assertTrue(this.service.unban(primary, "Alice", STAFF, STAFF_NAME, null).join());

        assertEquals(1, this.repository.nameLookupCalls.get());
        assertEquals(2, this.repository.deactivations.size());
        assertEquals(primary, this.repository.deactivations.get(0).targetUuid());
        assertEquals(resolved, this.repository.deactivations.get(1).targetUuid());
    }

    @Test
    void unbanByNameDoesNotFallBackWhenTheUuidPathWorked() {
        UUID target = UUID.randomUUID();
        this.repository.defaultDeactivateResult = 1;
        this.repository.nameLookup = Optional.of(UUID.randomUUID());

        assertTrue(this.service.unban(target, "Alice", STAFF, STAFF_NAME, null).join());

        assertEquals(0, this.repository.nameLookupCalls.get());
        assertEquals(1, this.repository.deactivations.size());
    }

    // ------------------------------------------------------------------
    // Audit trail
    // ------------------------------------------------------------------

    @Test
    void creatingABanRecordsOneAuditEntry() {
        UUID target = UUID.randomUUID();

        this.service.ban(target, "Alice", STAFF, STAFF_NAME, "hack").join();

        assertEquals(1, this.audit.entries.size());
        RecordingAuditSink.Entry entry = this.audit.entries.get(0);
        assertEquals(STAFF_NAME, entry.actor());
        assertEquals("punishment.create", entry.action());
        assertTrue(entry.target().startsWith("Alice(" + target));
        assertTrue(entry.detail().contains("type=BAN"));
        assertTrue(entry.detail().contains("reason=hack"));
        assertTrue(entry.detail().contains("expires=permanent"));
    }

    @Test
    void duplicatePunishmentIsNotAuditedAgain() {
        UUID target = UUID.randomUUID();
        this.repository.activeBans.put(target, Optional.of(newPunishment(target, PunishmentType.BAN, null)));

        this.service.ban(target, "Alice", STAFF, STAFF_NAME, "hack").join();

        assertTrue(this.audit.entries.isEmpty(), "a reused punishment was never created");
    }

    @Test
    void liftingRecordsTheReasonAndCount() {
        UUID target = UUID.randomUUID();
        this.repository.defaultDeactivateResult = 2;

        this.service.unban(target, STAFF, STAFF_NAME, "appeal").join();
        this.service.clearWarnings(target, STAFF, STAFF_NAME, null).join();

        assertEquals(2, this.audit.entries.size());
        assertEquals("punishment.unban", this.audit.entries.get(0).action());
        assertTrue(this.audit.entries.get(0).detail().contains("reason=appeal"));
        assertTrue(this.audit.entries.get(0).detail().contains("lifted=2"));
        assertEquals("warnings.clear", this.audit.entries.get(1).action());
        assertTrue(this.audit.entries.get(1).detail().contains("cleared=2"));
    }

    @Test
    void escalationExecutionRecordsTheCommandAndAttempt() {
        UUID target = UUID.randomUUID();

        this.service.executeConfiguredPunishment(target, "Alice", STAFF, STAFF_NAME, PunishmentType.TEMPBAN,
                60_000L, "spam", "punish1", 3).join();

        RecordingAuditSink.Entry escalation = this.audit.entries.stream()
                .filter(entry -> entry.action().equals("escalation.execute"))
                .findFirst()
                .orElseThrow();
        assertTrue(escalation.detail().contains("command=punish1"));
        assertTrue(escalation.detail().contains("attempt=3"));
    }

    // ------------------------------------------------------------------
    // Cached reads
    // ------------------------------------------------------------------

    @Test
    void getActiveBanUsesTheCacheAfterTheFirstMiss() {
        UUID target = UUID.randomUUID();
        Punishment ban = newPunishment(target, PunishmentType.BAN, null);
        this.repository.activeBans.put(target, Optional.of(ban));

        assertEquals(Optional.of(ban), this.service.getActiveBan(target).join());
        assertEquals(Optional.of(ban), this.service.getActiveBan(target).join());
        assertEquals(1, this.repository.getActiveBanCalls.get());
    }

    @Test
    void findActiveBanCachesIpBansUnderTheIpKey() {
        UUID target = UUID.randomUUID();
        Punishment ipBan = newPunishment(target, PunishmentType.BANIP, "192.0.2.1");
        this.repository.findActiveBanResult = Optional.of(ipBan);

        assertEquals(Optional.of(ipBan), this.service.findActiveBan(target, "::FFFF:192.0.2.1").join());

        assertEquals(Optional.of(ipBan), this.cache.getActiveIpBan("192.0.2.1"));
        assertNull(this.cache.getActiveBan(target));
    }

    @Test
    void findActiveBanCachesNegativeResults() {
        UUID target = UUID.randomUUID();

        assertEquals(Optional.empty(), this.service.findActiveBan(target, null).join());

        assertEquals(Optional.empty(), this.cache.getActiveBan(target));
        assertEquals(Optional.empty(), this.service.findActiveBan(target, null).join());
        assertEquals(1, this.repository.findActiveBanCalls.get(), "a cached negative result must skip the query");
    }

    // ------------------------------------------------------------------
    // Fixtures
    // ------------------------------------------------------------------

    private static Punishment newPunishment(UUID target, PunishmentType type, String ipAddress) {
        return Punishment.create(target, "Alice", ipAddress, STAFF, STAFF_NAME, type, "reason", null,
                Instant.now(), null).withId(7);
    }

    private static final class RecordingNotifier implements PunishmentNotifier {
        final List<Punishment> created = new CopyOnWriteArrayList<>();
        final List<Punishment> muted = new CopyOnWriteArrayList<>();
        final List<Punishment> warned = new CopyOnWriteArrayList<>();
        final List<Punishment> kicked = new CopyOnWriteArrayList<>();
        volatile boolean online = true;

        @Override
        public boolean isOnline(UUID playerUuid) {
            return this.online;
        }

        @Override
        public void created(Punishment punishment) {
            this.created.add(punishment);
        }

        @Override
        public void muted(Punishment punishment) {
            this.muted.add(punishment);
        }

        @Override
        public void warned(Punishment punishment) {
            this.warned.add(punishment);
        }

        @Override
        public void kicked(Punishment punishment) {
            this.kicked.add(punishment);
        }

        @Override
        public boolean consumeKickLeaveMessageSuppression(UUID playerUuid) {
            return false;
        }
    }

    private static final class RecordingAuditSink implements AuditSink {
        record Entry(String actor, String action, String target, String detail) {
        }

        final List<Entry> entries = new CopyOnWriteArrayList<>();

        @Override
        public void record(String actor, String action, String target, String detail) {
            this.entries.add(new Entry(actor, action, target, detail));
        }
    }
}
