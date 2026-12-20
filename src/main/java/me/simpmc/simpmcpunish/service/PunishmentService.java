package me.simpmc.simpmcpunish.service;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import me.simpmc.simpmcpunish.cache.CacheManager;
import me.simpmc.simpmcpunish.database.PunishmentRepository;
import me.simpmc.simpmcpunish.model.Punishment;
import me.simpmc.simpmcpunish.model.PunishmentType;
import me.simpmc.simpmcpunish.util.AuditSink;
import me.simpmc.simpmcpunish.util.MessageSource;
import me.simpmc.simpmcpunish.util.TimeUtil;

/**
 * Punishment business logic: creation, lifting and cached reads.
 *
 * <p>Contains no Bukkit or Minecraft text types. Everything that touches the server
 * (disconnect screens, kicks, notices) is delegated to
 * {@link PunishmentNotifier}; persistence goes through
 * {@link PunishmentRepository}; per-player serialisation goes through
 * {@link PlayerLockRegistry}.</p>
 *
 * <p>All futures complete on the database executor. The cache uses an epoch so an
 * in-flight read can never resurrect a value invalidated by a concurrent lift.</p>
 */
public final class PunishmentService {
    private final PunishmentRepository repository;
    private final CacheManager cache;
    private final PlayerLockRegistry locks;
    private final PunishmentNotifier notifier;
    private final MessageSource messages;
    private final AuditSink audit;

    public PunishmentService(PunishmentRepository repository, CacheManager cache, PlayerLockRegistry locks,
                             PunishmentNotifier notifier, MessageSource messages, AuditSink audit) {
        this.repository = repository;
        this.cache = cache;
        this.locks = locks;
        this.notifier = notifier;
        this.messages = messages;
        this.audit = audit == null ? AuditSink.noop() : audit;
    }

    /** Number of targets with a queued or running mutation (diagnostics). */
    public int pendingLocks() {
        return this.locks.pending();
    }

    // ------------------------------------------------------------------
    // Punishment creation
    // ------------------------------------------------------------------

    public CompletableFuture<PunishResult> ban(UUID targetUuid, String targetName, UUID staffUuid, String staffName,
                                               String reason) {
        return this.createPunishment(targetUuid, targetName, staffUuid, staffName, PunishmentType.BAN, reason, null,
                null);
    }

    public CompletableFuture<PunishResult> tempban(UUID targetUuid, String targetName, UUID staffUuid, String staffName,
                                                   long durationMillis, String reason) {
        return this.createPunishment(targetUuid, targetName, staffUuid, staffName, PunishmentType.TEMPBAN, reason,
                TimeUtil.getExpiryInstant(durationMillis), null);
    }

    public CompletableFuture<PunishResult> mute(UUID targetUuid, String targetName, UUID staffUuid, String staffName,
                                                String reason) {
        return this.createPunishment(targetUuid, targetName, staffUuid, staffName, PunishmentType.MUTE, reason, null,
                null);
    }

    public CompletableFuture<PunishResult> tempmute(UUID targetUuid, String targetName, UUID staffUuid,
                                                    String staffName, long durationMillis, String reason) {
        return this.createPunishment(targetUuid, targetName, staffUuid, staffName, PunishmentType.TEMPMUTE, reason,
                TimeUtil.getExpiryInstant(durationMillis), null);
    }

    public CompletableFuture<PunishResult> warn(UUID targetUuid, String targetName, UUID staffUuid, String staffName,
                                                String reason) {
        return this.createPunishment(targetUuid, targetName, staffUuid, staffName, PunishmentType.WARN, reason, null,
                null);
    }

    public CompletableFuture<PunishResult> tempwarn(UUID targetUuid, String targetName, UUID staffUuid,
                                                    String staffName, long durationMillis, String reason) {
        return this.createPunishment(targetUuid, targetName, staffUuid, staffName, PunishmentType.TEMPWARN, reason,
                TimeUtil.getExpiryInstant(durationMillis), null);
    }

    public CompletableFuture<PunishResult> banIp(UUID targetUuid, String targetName, String ipAddress, UUID staffUuid,
                                                 String staffName, String reason) {
        return this.createBoth(targetUuid, targetName, ipAddress, staffUuid, staffName,
                PunishmentType.BAN, PunishmentType.BANIP, reason, null);
    }

    public CompletableFuture<PunishResult> tempbanIp(UUID targetUuid, String targetName, String ipAddress,
                                                     UUID staffUuid, String staffName, long durationMillis,
                                                     String reason) {
        return this.createBoth(targetUuid, targetName, ipAddress, staffUuid, staffName,
                PunishmentType.TEMPBAN, PunishmentType.TEMPBANIP, reason, TimeUtil.getExpiryInstant(durationMillis));
    }

    public CompletableFuture<PunishResult> muteIp(UUID targetUuid, String targetName, String ipAddress, UUID staffUuid,
                                                  String staffName, String reason) {
        return this.createBoth(targetUuid, targetName, ipAddress, staffUuid, staffName,
                PunishmentType.MUTE, PunishmentType.MUTEIP, reason, null);
    }

    public CompletableFuture<PunishResult> tempmuteIp(UUID targetUuid, String targetName, String ipAddress,
                                                      UUID staffUuid, String staffName, long durationMillis,
                                                      String reason) {
        return this.createBoth(targetUuid, targetName, ipAddress, staffUuid, staffName,
                PunishmentType.MUTE, PunishmentType.MUTEIP, reason, TimeUtil.getExpiryInstant(durationMillis));
    }

    public CompletableFuture<PunishResult> kick(UUID targetUuid, String targetName, UUID staffUuid, String staffName,
                                                String reason) {
        return this.createKick(targetUuid, targetName, staffUuid, staffName, reason, null);
    }

    public CompletableFuture<PunishResult> executeConfiguredPunishment(UUID targetUuid, String targetName,
                                                                       UUID staffUuid, String staffName,
                                                                       PunishmentType type, long durationMillis,
                                                                       String reason, String sourceCommand) {
        return this.executeConfiguredPunishment(targetUuid, targetName, staffUuid, staffName, type,
                durationMillis, reason, sourceCommand, 0);
    }

    /**
     * Executes a configured (escalation) punishment and, when {@code attempt} is
     * positive, records the escalation attempt in the audit log.
     */
    public CompletableFuture<PunishResult> executeConfiguredPunishment(UUID targetUuid, String targetName,
                                                                       UUID staffUuid, String staffName,
                                                                       PunishmentType type, long durationMillis,
                                                                       String reason, String sourceCommand,
                                                                       int attempt) {
        Instant expiresAt = type.isTemporary() ? TimeUtil.getExpiryInstant(durationMillis) : null;
        CompletableFuture<PunishResult> result;
        if (type == PunishmentType.KICK) {
            result = this.createKick(targetUuid, targetName, staffUuid, staffName, reason, sourceCommand);
        } else {
            result = switch (type) {
                case BAN, MUTE, WARN -> this.createPunishment(targetUuid, targetName, staffUuid, staffName, type,
                        reason, null, sourceCommand);
                case TEMPBAN, TEMPMUTE, TEMPWARN -> this.createPunishment(targetUuid, targetName, staffUuid,
                        staffName, type, reason, expiresAt, sourceCommand);
                default -> CompletableFuture.failedFuture(
                        new IllegalArgumentException("不支持的自定义处罚类型: " + type));
            };
        }
        if (sourceCommand == null || attempt <= 0) {
            return result;
        }
        return result.thenApply(punishResult -> {
            if (punishResult != null && punishResult.created()) {
                this.recordAudit(staffName, "escalation.execute", targetText(targetName, targetUuid, null),
                        "command=" + sourceCommand + ", attempt=" + attempt + ", "
                                + describe(punishResult.punishment()));
            }
            return punishResult;
        });
    }

    private CompletableFuture<PunishResult> createPunishment(UUID targetUuid, String targetName, UUID staffUuid,
                                                             String staffName, PunishmentType type, String reason,
                                                             Instant expiresAt, String sourceCommand) {
        String finalReason = this.normalizeReason(reason);
        boolean deduplicate = sourceCommand == null && (type.isBan() || type.isMute());
        Supplier<CompletableFuture<PunishResult>> action = () -> {
            CompletableFuture<Optional<Punishment>> existing = deduplicate ? this.findFamily(type, targetUuid)
                    : CompletableFuture.completedFuture(Optional.empty());
            return existing.thenCompose(active -> {
                if (active.isPresent()) {
                    // The caller reuses the active row and reports "already active
                    // (expires …)" instead of a misleading success.
                    return CompletableFuture.completedFuture(new PunishResult(active.get(), false));
                }
                Punishment punishment = Punishment.create(targetUuid, targetName, null, staffUuid, staffName, type,
                        finalReason, sourceCommand, Instant.now(), expiresAt);
                return this.repository.insert(punishment).thenApply(id -> {
                    Punishment saved = punishment.withId(id);
                    this.applyEffects(saved);
                    this.auditCreated(saved);
                    return new PunishResult(saved, true);
                });
            });
        };
        return this.locks.serialize(targetUuid, action);
    }

    private CompletableFuture<PunishResult> createBoth(UUID targetUuid, String targetName, String ipAddress,
                                                       UUID staffUuid, String staffName, PunishmentType uuidType,
                                                       PunishmentType ipType, String reason, Instant expiresAt) {
        String normalizedIp = PunishmentRepository.normalizeIp(ipAddress);
        String finalReason = this.normalizeReason(reason);
        Supplier<CompletableFuture<PunishResult>> action = () -> {
            Punishment uuidPunishment = Punishment.create(targetUuid, targetName, null, staffUuid, staffName, uuidType,
                    finalReason, null, Instant.now(), expiresAt);
            Punishment ipPunishment = Punishment.create(targetUuid, targetName, normalizedIp, staffUuid, staffName,
                    ipType, finalReason, null, Instant.now(), expiresAt);
            return this.repository.insertPair(uuidPunishment, ipPunishment).thenApply(ids -> {
                Punishment savedUuid = uuidPunishment.withId(ids[0]);
                Punishment savedIp = ipPunishment.withId(ids[1]);
                this.applyEffects(savedUuid);
                this.applyEffects(savedIp);
                this.auditCreated(savedUuid);
                this.auditCreated(savedIp);
                return new PunishResult(savedIp, true);
            });
        };
        return this.locks.serialize(targetUuid, action);
    }

    private CompletableFuture<PunishResult> createKick(UUID targetUuid, String targetName, UUID staffUuid,
                                                       String staffName, String reason, String sourceCommand) {
        if (!this.notifier.isOnline(targetUuid)) {
            return CompletableFuture.failedFuture(
                    new PlayerOfflineException(this.messages.raw("errors.player-not-online", "该玩家当前不在线。")));
        }
        String finalReason = this.normalizeReason(reason);
        Instant now = Instant.now();
        Punishment punishment = new Punishment(0, targetUuid, targetName, null, staffUuid, staffName,
                PunishmentType.KICK, finalReason, sourceCommand, now, null, false, staffUuid, staffName, now,
                this.messages.raw("punishments.kick.executed-reason", "已执行踢出"));
        return this.repository.insert(punishment).thenApply(id -> {
            Punishment saved = punishment.withId(id);
            this.notifier.kicked(saved);
            this.auditCreated(saved);
            return new PunishResult(saved, true);
        });
    }

    private CompletableFuture<Optional<Punishment>> findFamily(PunishmentType type, UUID targetUuid) {
        if (type.isBan()) {
            return this.repository.getActiveBan(targetUuid);
        }
        if (type.isMute()) {
            return this.repository.getActiveMute(targetUuid);
        }
        return CompletableFuture.completedFuture(Optional.empty());
    }

    private String normalizeReason(String reason) {
        if (reason == null || reason.isBlank()) {
            return this.messages.raw("punishments.no-reason", "未填写原因");
        }
        return reason.trim();
    }

    // ------------------------------------------------------------------
    // Lifting punishments
    // ------------------------------------------------------------------

    public CompletableFuture<Boolean> unban(UUID targetUuid, UUID staffUuid, String staffName, String reason) {
        String finalReason = reason != null ? reason : this.messages.raw("punishments.unban.default-reason", "已解除封禁");
        return this.locks.serialize(targetUuid, () -> this.repository.deactivate(targetUuid, staffUuid, staffName,
                finalReason, PunishmentType.BAN, PunishmentType.TEMPBAN,
                PunishmentType.BANIP, PunishmentType.TEMPBANIP).thenApply(count -> {
                    if (count > 0) {
                        this.cache.invalidateBan(targetUuid);
                        this.cache.invalidateAllIpBans();
                        this.recordAudit(staffName, "punishment.unban", targetUuid.toString(),
                                "reason=" + safe(finalReason) + ", lifted=" + count);
                        return true;
                    }
                    return false;
                }));
    }

    /**
     * Unbans a player by name, falling back to a case-insensitive lookup when
     * the offline UUID of the supplied name does not match the stored record
     * (Bedrock/Geyser players and proxies can compute a different UUID).
     */
    public CompletableFuture<Boolean> unban(UUID targetUuid, String targetName, UUID staffUuid, String staffName,
                                            String reason) {
        return this.unban(targetUuid, staffUuid, staffName, reason).thenCompose(success -> {
            if (success || targetName == null || targetName.isBlank()) {
                return CompletableFuture.completedFuture(success);
            }
            return this.repository.findActiveBanTargetByName(targetName).thenCompose(resolved ->
                    resolved.map(uuid -> this.unban(uuid, staffUuid, staffName, reason))
                            .orElseGet(() -> CompletableFuture.completedFuture(false)));
        });
    }

    public CompletableFuture<Boolean> unmute(UUID targetUuid, UUID staffUuid, String staffName, String reason) {
        String finalReason = reason != null ? reason : this.messages.raw("punishments.unmute.default-reason", "已解除禁言");
        return this.locks.serialize(targetUuid, () -> this.repository.deactivate(targetUuid, staffUuid, staffName,
                finalReason, PunishmentType.MUTE, PunishmentType.TEMPMUTE,
                PunishmentType.MUTEIP, PunishmentType.TEMPMUTEIP).thenApply(count -> {
                    if (count > 0) {
                        this.cache.invalidateMute(targetUuid);
                        this.cache.invalidateAllIpMutes();
                        this.recordAudit(staffName, "punishment.unmute", targetUuid.toString(),
                                "reason=" + safe(finalReason) + ", lifted=" + count);
                        return true;
                    }
                    return false;
                }));
    }

    /** Lifts IP-ban records only; the matching UUID ban is handled by {@link #unban}. */
    public CompletableFuture<Boolean> unbanIp(UUID targetUuid, String ipAddress, UUID staffUuid, String staffName,
                                              String reason) {
        String finalReason = reason != null ? reason
                : this.messages.raw("punishments.unbanip.default-reason", "已解除 IP 封禁");
        return this.locks.serialize(targetUuid, () -> this.repository.deactivateIp(ipAddress, staffUuid, staffName,
                finalReason, PunishmentType.BANIP, PunishmentType.TEMPBANIP).thenApply(count -> {
                    if (count > 0) {
                        this.cache.invalidateIpBan(ipAddress);
                        this.recordAudit(staffName, "punishment.unbanip",
                                targetUuid + " ip=" + safe(ipAddress),
                                "reason=" + safe(finalReason) + ", lifted=" + count);
                        return true;
                    }
                    return false;
                }));
    }

    /** Lifts IP-mute records only; the matching UUID mute is handled by {@link #unmute}. */
    public CompletableFuture<Boolean> unmuteIp(UUID targetUuid, String ipAddress, UUID staffUuid, String staffName,
                                               String reason) {
        String finalReason = reason != null ? reason
                : this.messages.raw("punishments.unmuteip.default-reason", "已解除 IP 禁言");
        return this.locks.serialize(targetUuid, () -> this.repository.deactivateIp(ipAddress, staffUuid, staffName,
                finalReason, PunishmentType.MUTEIP, PunishmentType.TEMPMUTEIP).thenApply(count -> {
                    if (count > 0) {
                        this.cache.invalidateIpMute(ipAddress);
                        this.recordAudit(staffName, "punishment.unmuteip",
                                targetUuid + " ip=" + safe(ipAddress),
                                "reason=" + safe(finalReason) + ", lifted=" + count);
                        return true;
                    }
                    return false;
                }));
    }

    public CompletableFuture<Integer> clearWarnings(UUID targetUuid, UUID staffUuid, String staffName, String reason) {
        String finalReason = reason != null ? reason
                : this.messages.raw("warnings.default-reason", "已清除警告");
        return this.repository.deactivate(targetUuid, staffUuid, staffName, finalReason,
                PunishmentType.WARN, PunishmentType.TEMPWARN).thenApply(count -> {
                    if (count != null && count > 0) {
                        this.recordAudit(staffName, "warnings.clear", targetUuid.toString(),
                                "reason=" + safe(finalReason) + ", cleared=" + count);
                    }
                    return count;
                });
    }

    // ------------------------------------------------------------------
    // Cached reads
    // ------------------------------------------------------------------

    public CompletableFuture<Optional<Punishment>> getActiveBan(UUID targetUuid) {
        Optional<Punishment> cached = this.cache.getActiveBan(targetUuid);
        if (cached != null) {
            return CompletableFuture.completedFuture(cached);
        }
        long epoch = this.cache.epoch();
        return this.repository.getActiveBan(targetUuid)
                .thenApply(active -> this.cacheAndReturn(active, () -> this.cache.cacheBan(targetUuid, active, epoch)));
    }

    public CompletableFuture<Optional<Punishment>> getActiveMute(UUID targetUuid) {
        Optional<Punishment> cached = this.cache.getActiveMute(targetUuid);
        if (cached != null) {
            return CompletableFuture.completedFuture(cached);
        }
        long epoch = this.cache.epoch();
        return this.repository.getActiveMute(targetUuid)
                .thenApply(active -> this.cacheAndReturn(active, () -> this.cache.cacheMute(targetUuid, active, epoch)));
    }

    public CompletableFuture<Optional<Punishment>> getActiveIpBan(String ipAddress) {
        String normalized = PunishmentRepository.normalizeIp(ipAddress);
        Optional<Punishment> cached = this.cache.getActiveIpBan(normalized);
        if (cached != null) {
            return CompletableFuture.completedFuture(cached);
        }
        long epoch = this.cache.epoch();
        return this.repository.getActiveIpBan(normalized)
                .thenApply(active -> this.cacheAndReturn(active,
                        () -> this.cache.cacheIpBan(normalized, active, epoch)));
    }

    public CompletableFuture<Optional<Punishment>> getActiveIpMute(String ipAddress) {
        String normalized = PunishmentRepository.normalizeIp(ipAddress);
        Optional<Punishment> cached = this.cache.getActiveIpMute(normalized);
        if (cached != null) {
            return CompletableFuture.completedFuture(cached);
        }
        long epoch = this.cache.epoch();
        return this.repository.getActiveIpMute(normalized)
                .thenApply(active -> this.cacheAndReturn(active,
                        () -> this.cache.cacheIpMute(normalized, active, epoch)));
    }

    /**
     * Single-query ban lookup for login. Caches the result under both the UUID
     * and the IP key when possible.
     */
    public CompletableFuture<Optional<Punishment>> findActiveBan(UUID targetUuid, String ipAddress) {
        String normalizedIp = PunishmentRepository.normalizeIp(ipAddress);
        Optional<Punishment> cachedUuid = this.cache.getActiveBan(targetUuid);
        if (cachedUuid != null && cachedUuid.isPresent()) {
            return CompletableFuture.completedFuture(cachedUuid);
        }
        Optional<Punishment> cachedIp = normalizedIp == null ? null : this.cache.getActiveIpBan(normalizedIp);
        if (cachedIp != null && cachedIp.isPresent()) {
            return CompletableFuture.completedFuture(cachedIp);
        }
        // Both caches already know the player is clean; skip the database round trip.
        if (cachedUuid != null && (normalizedIp == null || cachedIp != null)) {
            return CompletableFuture.completedFuture(Optional.empty());
        }
        long epoch = this.cache.epoch();
        return this.repository.findActiveBan(targetUuid, normalizedIp).thenApply(found -> {
            if (found.isPresent()) {
                Punishment punishment = found.get();
                if (punishment.type().isIpBan() && normalizedIp != null) {
                    this.cache.cacheIpBan(normalizedIp, found, epoch);
                } else {
                    this.cache.cacheBan(targetUuid, found, epoch);
                }
            } else {
                this.cache.cacheBan(targetUuid, Optional.empty(), epoch);
            }
            return found;
        });
    }

    private Optional<Punishment> cacheAndReturn(Optional<Punishment> value, Runnable cacheAction) {
        cacheAction.run();
        return value;
    }

    // ------------------------------------------------------------------
    // Audit trail
    // ------------------------------------------------------------------

    private void auditCreated(Punishment punishment) {
        this.recordAudit(punishment.staffName(), "punishment.create",
                targetText(punishment.targetName(), punishment.targetUuid(), punishment.targetIp()),
                describe(punishment));
    }

    /** Records one audit event; never throws and never blocks the punishment path. */
    private void recordAudit(String actor, String action, String target, String detail) {
        try {
            this.audit.record(actor == null || actor.isBlank() ? "system" : actor, action,
                    target == null ? "-" : target, detail == null ? "-" : detail);
        } catch (RuntimeException ignored) {
            // Auditing is best-effort and must never break a punishment.
        }
    }

    private static String describe(Punishment punishment) {
        return "type=" + punishment.type().name()
                + ", reason=" + safe(punishment.reason())
                + ", expires=" + (punishment.expiresAt() == null ? "permanent" : punishment.expiresAt());
    }

    private static String targetText(String name, UUID uuid, String ipAddress) {
        StringBuilder target = new StringBuilder();
        target.append(name == null || name.isBlank() ? "unknown" : name);
        if (uuid != null) {
            target.append("(").append(uuid).append(")");
        }
        if (ipAddress != null && !ipAddress.isBlank()) {
            target.append(" ip=").append(ipAddress);
        }
        return target.toString();
    }

    private static String safe(String value) {
        return value == null || value.isBlank() ? "-" : value;
    }

    public CompletableFuture<List<Punishment>> getHistory(UUID targetUuid) {
        return this.repository.getHistory(targetUuid);
    }

    public CompletableFuture<Optional<Punishment>> getPunishmentById(int id) {
        return this.repository.getById(id);
    }

    public CompletableFuture<Integer> countBySourceCommand(UUID targetUuid, String sourceCommand) {
        return this.repository.countBySourceCommand(targetUuid, sourceCommand);
    }

    public CompletableFuture<List<Punishment>> getActiveWarnings(UUID targetUuid) {
        return this.repository.getActiveWarnings(targetUuid);
    }

    public CompletableFuture<Optional<String>> getPlayerIp(UUID targetUuid) {
        return this.repository.getPlayerIp(targetUuid);
    }

    public CompletableFuture<Optional<String>> getActiveIpBanByUUID(UUID targetUuid) {
        return this.repository.getActiveIpBanByUUID(targetUuid);
    }

    public CompletableFuture<Optional<String>> getActiveIpMuteByUUID(UUID targetUuid) {
        return this.repository.getActiveIpMuteByUUID(targetUuid);
    }

    // ------------------------------------------------------------------
    // Write-side cache priming and notifications
    // ------------------------------------------------------------------

    /**
     * Applies the write-side cache priming and server notification for a freshly
     * inserted punishment, mirroring the previous manager behaviour exactly.
     */
    private void applyEffects(Punishment punishment) {
        if (punishment.type().isBan()) {
            if (punishment.targetIp() == null) {
                this.cache.putBan(punishment.targetUuid(), Optional.of(punishment));
            } else {
                this.cache.putIpBan(punishment.targetIp(), Optional.of(punishment));
                this.cache.putBan(punishment.targetUuid(), Optional.of(punishment));
            }
            this.notifier.created(punishment);
        } else if (punishment.type().isMute()) {
            if (punishment.targetIp() == null) {
                this.cache.putMute(punishment.targetUuid(), Optional.of(punishment));
            } else {
                this.cache.putIpMute(punishment.targetIp(), Optional.of(punishment));
                this.cache.putMute(punishment.targetUuid(), Optional.of(punishment));
            }
            this.notifier.muted(punishment);
        } else if (punishment.type().isWarning()) {
            this.notifier.warned(punishment);
        }
    }
}
