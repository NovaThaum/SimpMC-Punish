package me.simpmc.simpmcpunish.database;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import me.simpmc.simpmcpunish.model.Punishment;
import me.simpmc.simpmcpunish.model.PunishmentType;

/**
 * Persistence surface consumed by the service layer.
 *
 * <p>This interface deliberately contains no Bukkit or JDBC types so the
 * business logic can be unit tested against a hand-written fake. The production
 * implementation is {@link PunishmentDAO}; the page query used by
 * {@code /banlist} stays on the concrete DAO because it is presentation-specific.</p>
 */
public interface PunishmentRepository {
    /** Maximum number of history rows returned by {@link #getHistory(java.util.UUID)}. */
    int HISTORY_LIMIT = 50;

    // ------------------------------------------------------------------
    // Writes
    // ------------------------------------------------------------------

    CompletableFuture<Integer> insert(Punishment punishment);

    CompletableFuture<int[]> insertPair(Punishment first, Punishment second);

    CompletableFuture<Integer> deactivate(UUID targetUuid, UUID removedByUuid, String removedByName,
                                          String reason, PunishmentType... types);

    CompletableFuture<Integer> deactivateIp(String ipAddress, UUID removedByUuid, String removedByName,
                                            String reason, PunishmentType... types);

    // ------------------------------------------------------------------
    // Reads
    // ------------------------------------------------------------------

    CompletableFuture<Optional<Punishment>> getActiveBan(UUID targetUuid);

    CompletableFuture<Optional<Punishment>> getActiveMute(UUID targetUuid);

    CompletableFuture<Optional<Punishment>> getActiveIpBan(String ipAddress);

    CompletableFuture<Optional<Punishment>> getActiveIpMute(String ipAddress);

    CompletableFuture<Optional<Punishment>> findActiveBan(UUID targetUuid, String ipAddress);

    CompletableFuture<List<Punishment>> getHistory(UUID targetUuid);

    CompletableFuture<List<Punishment>> getActiveWarnings(UUID targetUuid);

    CompletableFuture<Optional<Punishment>> getById(int id);

    CompletableFuture<Integer> countBySourceCommand(UUID targetUuid, String sourceCommand);

    CompletableFuture<Optional<UUID>> findActiveBanTargetByName(String targetName);

    CompletableFuture<Optional<String>> getPlayerIp(UUID uuid);

    CompletableFuture<Optional<String>> getActiveIpBanByUUID(UUID targetUuid);

    CompletableFuture<Optional<String>> getActiveIpMuteByUUID(UUID targetUuid);

    // ------------------------------------------------------------------
    // Maintenance
    // ------------------------------------------------------------------

    CompletableFuture<Integer> cleanupExpired();

    CompletableFuture<Integer> pruneInactive(Instant olderThan, int limit);

    /**
     * Normalises IPv4-mapped IPv6 addresses so cache keys and queries match.
     *
     * <p>Kept as a static interface method so callers do not need the concrete
     * DAO (and therefore no database dependency) just for this transform.</p>
     */
    static String normalizeIp(String ipAddress) {
        if (ipAddress == null) {
            return null;
        }
        String normalized = ipAddress.toLowerCase(Locale.ROOT);
        return normalized.startsWith("::ffff:") ? normalized.substring(7) : normalized;
    }
}
