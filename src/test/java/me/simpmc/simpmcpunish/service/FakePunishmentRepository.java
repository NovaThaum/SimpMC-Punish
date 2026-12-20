package me.simpmc.simpmcpunish.service;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import me.simpmc.simpmcpunish.database.PunishmentRepository;
import me.simpmc.simpmcpunish.model.Punishment;
import me.simpmc.simpmcpunish.model.PunishmentType;

/**
 * Hand-written fake of {@link PunishmentRepository}.
 *
 * <p>Mockito is not on the root test classpath, so the service and maintenance
 * tests configure this fake directly. It records every mutation and lets tests
 * pre-seed the read methods.</p>
 */
final class FakePunishmentRepository implements PunishmentRepository {
    record Deactivation(UUID targetUuid, UUID removedByUuid, String removedByName, String reason,
                        List<PunishmentType> types) {
    }

    record IpDeactivation(String ipAddress, UUID removedByUuid, String removedByName, String reason,
                          List<PunishmentType> types) {
    }

    final List<Punishment> inserted = new CopyOnWriteArrayList<>();
    final List<List<Punishment>> insertedPairs = new CopyOnWriteArrayList<>();
    final List<Deactivation> deactivations = new CopyOnWriteArrayList<>();
    final List<IpDeactivation> ipDeactivations = new CopyOnWriteArrayList<>();
    final List<Instant> pruneOlderThan = new CopyOnWriteArrayList<>();
    final List<Integer> pruneLimits = new CopyOnWriteArrayList<>();
    final Map<UUID, Optional<Punishment>> activeBans = new ConcurrentHashMap<>();
    final Map<UUID, Optional<Punishment>> activeMutes = new ConcurrentHashMap<>();
    final Map<String, Optional<Punishment>> activeIpBans = new ConcurrentHashMap<>();
    final Map<String, Optional<Punishment>> activeIpMutes = new ConcurrentHashMap<>();
    final AtomicInteger getActiveBanCalls = new AtomicInteger();
    final AtomicInteger findActiveBanCalls = new AtomicInteger();
    final AtomicInteger nameLookupCalls = new AtomicInteger();

    volatile int defaultDeactivateResult;
    final Map<UUID, Integer> deactivateResults = new ConcurrentHashMap<>();
    volatile int deactivateIpResult;
    volatile int cleanupResult;
    volatile int pruneResult;
    volatile int cleanupCalls;
    volatile CompletableFuture<Integer> cleanupFuture;
    volatile CompletableFuture<Integer> pruneFuture;
    volatile Optional<Punishment> findActiveBanResult = Optional.empty();
    volatile Optional<UUID> nameLookup = Optional.empty();
    private final AtomicInteger nextId = new AtomicInteger(1);

    @Override
    public CompletableFuture<Integer> insert(Punishment punishment) {
        this.inserted.add(punishment);
        return CompletableFuture.completedFuture(this.nextId.getAndIncrement());
    }

    @Override
    public CompletableFuture<int[]> insertPair(Punishment first, Punishment second) {
        this.inserted.add(first);
        this.inserted.add(second);
        this.insertedPairs.add(List.of(first, second));
        return CompletableFuture.completedFuture(new int[]{this.nextId.getAndIncrement(), this.nextId.getAndIncrement()});
    }

    @Override
    public CompletableFuture<Integer> deactivate(UUID targetUuid, UUID removedByUuid, String removedByName,
                                                 String reason, PunishmentType... types) {
        this.deactivations.add(new Deactivation(targetUuid, removedByUuid, removedByName, reason, List.of(types)));
        return CompletableFuture.completedFuture(
                this.deactivateResults.getOrDefault(targetUuid, this.defaultDeactivateResult));
    }

    @Override
    public CompletableFuture<Integer> deactivateIp(String ipAddress, UUID removedByUuid, String removedByName,
                                                   String reason, PunishmentType... types) {
        this.ipDeactivations.add(new IpDeactivation(ipAddress, removedByUuid, removedByName, reason, List.of(types)));
        return CompletableFuture.completedFuture(this.deactivateIpResult);
    }

    @Override
    public CompletableFuture<Optional<Punishment>> getActiveBan(UUID targetUuid) {
        this.getActiveBanCalls.incrementAndGet();
        return CompletableFuture.completedFuture(this.activeBans.getOrDefault(targetUuid, Optional.empty()));
    }

    @Override
    public CompletableFuture<Optional<Punishment>> getActiveMute(UUID targetUuid) {
        return CompletableFuture.completedFuture(this.activeMutes.getOrDefault(targetUuid, Optional.empty()));
    }

    @Override
    public CompletableFuture<Optional<Punishment>> getActiveIpBan(String ipAddress) {
        return CompletableFuture.completedFuture(this.activeIpBans.getOrDefault(ipAddress, Optional.empty()));
    }

    @Override
    public CompletableFuture<Optional<Punishment>> getActiveIpMute(String ipAddress) {
        return CompletableFuture.completedFuture(this.activeIpMutes.getOrDefault(ipAddress, Optional.empty()));
    }

    @Override
    public CompletableFuture<Optional<Punishment>> findActiveBan(UUID targetUuid, String ipAddress) {
        this.findActiveBanCalls.incrementAndGet();
        return CompletableFuture.completedFuture(this.findActiveBanResult);
    }

    @Override
    public CompletableFuture<List<Punishment>> getHistory(UUID targetUuid) {
        return CompletableFuture.completedFuture(List.of());
    }

    @Override
    public CompletableFuture<List<Punishment>> getActiveWarnings(UUID targetUuid) {
        return CompletableFuture.completedFuture(List.of());
    }

    @Override
    public CompletableFuture<Optional<Punishment>> getById(int id) {
        return CompletableFuture.completedFuture(Optional.empty());
    }

    @Override
    public CompletableFuture<Integer> countBySourceCommand(UUID targetUuid, String sourceCommand) {
        return CompletableFuture.completedFuture(0);
    }

    @Override
    public CompletableFuture<Optional<UUID>> findActiveBanTargetByName(String targetName) {
        this.nameLookupCalls.incrementAndGet();
        return CompletableFuture.completedFuture(this.nameLookup);
    }

    @Override
    public CompletableFuture<Optional<String>> getPlayerIp(UUID uuid) {
        return CompletableFuture.completedFuture(Optional.empty());
    }

    @Override
    public CompletableFuture<Optional<String>> getActiveIpBanByUUID(UUID targetUuid) {
        return CompletableFuture.completedFuture(Optional.empty());
    }

    @Override
    public CompletableFuture<Optional<String>> getActiveIpMuteByUUID(UUID targetUuid) {
        return CompletableFuture.completedFuture(Optional.empty());
    }

    @Override
    public CompletableFuture<Integer> cleanupExpired() {
        this.cleanupCalls++;
        CompletableFuture<Integer> controlled = this.cleanupFuture;
        return controlled != null ? controlled : CompletableFuture.completedFuture(this.cleanupResult);
    }

    @Override
    public CompletableFuture<Integer> pruneInactive(Instant olderThan, int limit) {
        this.pruneOlderThan.add(olderThan);
        this.pruneLimits.add(limit);
        CompletableFuture<Integer> controlled = this.pruneFuture;
        return controlled != null ? controlled : CompletableFuture.completedFuture(this.pruneResult);
    }
}
