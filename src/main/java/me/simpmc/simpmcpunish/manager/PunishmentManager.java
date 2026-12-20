package me.simpmc.simpmcpunish.manager;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import me.simpmc.simpmcpunish.model.Punishment;
import me.simpmc.simpmcpunish.model.PunishmentType;
import me.simpmc.simpmcpunish.notify.BukkitPunishmentNotifier;
import me.simpmc.simpmcpunish.service.PunishResult;
import me.simpmc.simpmcpunish.service.PunishmentService;
import me.simpmc.simpmcpunish.util.DurationText;
import net.kyori.adventure.text.Component;

/**
 * Thin facade over {@link PunishmentService} kept for the command/GUI/listener
 * call sites.
 *
 * <p>It contains no SQL, no locking and no screen building: every method is a
 * single delegation. New code should depend on the service or notifier directly.</p>
 */
public final class PunishmentManager {
    private final PunishmentService service;
    private final BukkitPunishmentNotifier notifier;
    private final DurationText durationText;

    public PunishmentManager(PunishmentService service, BukkitPunishmentNotifier notifier, DurationText durationText) {
        this.service = service;
        this.notifier = notifier;
        this.durationText = durationText;
    }

    public DurationText durationText() {
        return this.durationText;
    }

    // ------------------------------------------------------------------
    // Creation
    // ------------------------------------------------------------------

    public CompletableFuture<PunishResult> ban(UUID targetUuid, String targetName, UUID staffUuid, String staffName,
                                               String reason) {
        return this.service.ban(targetUuid, targetName, staffUuid, staffName, reason);
    }

    public CompletableFuture<PunishResult> tempban(UUID targetUuid, String targetName, UUID staffUuid,
                                                   String staffName, long durationMillis, String reason) {
        return this.service.tempban(targetUuid, targetName, staffUuid, staffName, durationMillis, reason);
    }

    public CompletableFuture<PunishResult> mute(UUID targetUuid, String targetName, UUID staffUuid, String staffName,
                                                String reason) {
        return this.service.mute(targetUuid, targetName, staffUuid, staffName, reason);
    }

    public CompletableFuture<PunishResult> tempmute(UUID targetUuid, String targetName, UUID staffUuid,
                                                    String staffName, long durationMillis, String reason) {
        return this.service.tempmute(targetUuid, targetName, staffUuid, staffName, durationMillis, reason);
    }

    public CompletableFuture<PunishResult> warn(UUID targetUuid, String targetName, UUID staffUuid, String staffName,
                                                String reason) {
        return this.service.warn(targetUuid, targetName, staffUuid, staffName, reason);
    }

    public CompletableFuture<PunishResult> tempwarn(UUID targetUuid, String targetName, UUID staffUuid,
                                                    String staffName, long durationMillis, String reason) {
        return this.service.tempwarn(targetUuid, targetName, staffUuid, staffName, durationMillis, reason);
    }

    public CompletableFuture<PunishResult> banIp(UUID targetUuid, String targetName, String ipAddress, UUID staffUuid,
                                                 String staffName, String reason) {
        return this.service.banIp(targetUuid, targetName, ipAddress, staffUuid, staffName, reason);
    }

    public CompletableFuture<PunishResult> tempbanIp(UUID targetUuid, String targetName, String ipAddress,
                                                     UUID staffUuid, String staffName, long durationMillis,
                                                     String reason) {
        return this.service.tempbanIp(targetUuid, targetName, ipAddress, staffUuid, staffName, durationMillis, reason);
    }

    public CompletableFuture<PunishResult> muteIp(UUID targetUuid, String targetName, String ipAddress, UUID staffUuid,
                                                  String staffName, String reason) {
        return this.service.muteIp(targetUuid, targetName, ipAddress, staffUuid, staffName, reason);
    }

    public CompletableFuture<PunishResult> tempmuteIp(UUID targetUuid, String targetName, String ipAddress,
                                                      UUID staffUuid, String staffName, long durationMillis,
                                                      String reason) {
        return this.service.tempmuteIp(targetUuid, targetName, ipAddress, staffUuid, staffName, durationMillis,
                reason);
    }

    public CompletableFuture<PunishResult> kick(UUID targetUuid, String targetName, UUID staffUuid, String staffName,
                                                String reason) {
        return this.service.kick(targetUuid, targetName, staffUuid, staffName, reason);
    }

    public CompletableFuture<PunishResult> executeConfiguredPunishment(UUID targetUuid, String targetName,
                                                                       UUID staffUuid, String staffName,
                                                                       PunishmentType type, long durationMillis,
                                                                       String reason, String sourceCommand) {
        return this.service.executeConfiguredPunishment(targetUuid, targetName, staffUuid, staffName, type,
                durationMillis, reason, sourceCommand);
    }

    public CompletableFuture<PunishResult> executeConfiguredPunishment(UUID targetUuid, String targetName,
                                                                       UUID staffUuid, String staffName,
                                                                       PunishmentType type, long durationMillis,
                                                                       String reason, String sourceCommand,
                                                                       int attempt) {
        return this.service.executeConfiguredPunishment(targetUuid, targetName, staffUuid, staffName, type,
                durationMillis, reason, sourceCommand, attempt);
    }

    // ------------------------------------------------------------------
    // Lifting
    // ------------------------------------------------------------------

    public CompletableFuture<Boolean> unban(UUID targetUuid, UUID staffUuid, String staffName, String reason) {
        return this.service.unban(targetUuid, staffUuid, staffName, reason);
    }

    public CompletableFuture<Boolean> unban(UUID targetUuid, String targetName, UUID staffUuid, String staffName,
                                            String reason) {
        return this.service.unban(targetUuid, targetName, staffUuid, staffName, reason);
    }

    public CompletableFuture<Boolean> unmute(UUID targetUuid, UUID staffUuid, String staffName, String reason) {
        return this.service.unmute(targetUuid, staffUuid, staffName, reason);
    }

    public CompletableFuture<Boolean> unbanIp(UUID targetUuid, String ipAddress, UUID staffUuid, String staffName,
                                              String reason) {
        return this.service.unbanIp(targetUuid, ipAddress, staffUuid, staffName, reason);
    }

    public CompletableFuture<Boolean> unmuteIp(UUID targetUuid, String ipAddress, UUID staffUuid, String staffName,
                                               String reason) {
        return this.service.unmuteIp(targetUuid, ipAddress, staffUuid, staffName, reason);
    }

    public CompletableFuture<Integer> clearWarnings(UUID targetUuid, UUID staffUuid, String staffName, String reason) {
        return this.service.clearWarnings(targetUuid, staffUuid, staffName, reason);
    }

    // ------------------------------------------------------------------
    // Queries
    // ------------------------------------------------------------------

    public CompletableFuture<Optional<Punishment>> getActiveBan(UUID targetUuid) {
        return this.service.getActiveBan(targetUuid);
    }

    public CompletableFuture<Optional<Punishment>> getActiveMute(UUID targetUuid) {
        return this.service.getActiveMute(targetUuid);
    }

    public CompletableFuture<Optional<Punishment>> getActiveIpBan(String ipAddress) {
        return this.service.getActiveIpBan(ipAddress);
    }

    public CompletableFuture<Optional<Punishment>> getActiveIpMute(String ipAddress) {
        return this.service.getActiveIpMute(ipAddress);
    }

    public CompletableFuture<Optional<Punishment>> findActiveBan(UUID targetUuid, String ipAddress) {
        return this.service.findActiveBan(targetUuid, ipAddress);
    }

    public CompletableFuture<List<Punishment>> getHistory(UUID targetUuid) {
        return this.service.getHistory(targetUuid);
    }

    public CompletableFuture<Optional<Punishment>> getPunishmentById(int id) {
        return this.service.getPunishmentById(id);
    }

    public CompletableFuture<Integer> countBySourceCommand(UUID targetUuid, String sourceCommand) {
        return this.service.countBySourceCommand(targetUuid, sourceCommand);
    }

    public CompletableFuture<List<Punishment>> getActiveWarnings(UUID targetUuid) {
        return this.service.getActiveWarnings(targetUuid);
    }

    public CompletableFuture<Optional<String>> getPlayerIp(UUID targetUuid) {
        return this.service.getPlayerIp(targetUuid);
    }

    public CompletableFuture<Optional<String>> getActiveIpBanByUUID(UUID targetUuid) {
        return this.service.getActiveIpBanByUUID(targetUuid);
    }

    public CompletableFuture<Optional<String>> getActiveIpMuteByUUID(UUID targetUuid) {
        return this.service.getActiveIpMuteByUUID(targetUuid);
    }

    // ------------------------------------------------------------------
    // Server-side screens
    // ------------------------------------------------------------------

    public Component buildDisconnectMessage(String playerName, String staffName, PunishmentType type,
                                            String reason, Instant expiresAt) {
        return this.notifier.buildDisconnectMessage(playerName, staffName, type, reason, expiresAt);
    }

    public boolean consumeKickLeaveMessageSuppression(UUID playerUuid) {
        return this.notifier.consumeKickLeaveMessageSuppression(playerUuid);
    }

    public String resolveName(UUID uuid) {
        return this.notifier.resolveName(uuid);
    }
}
