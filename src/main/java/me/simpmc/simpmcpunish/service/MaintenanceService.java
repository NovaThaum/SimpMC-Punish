package me.simpmc.simpmcpunish.service;

import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Logger;
import me.simpmc.simpmcpunish.database.PunishmentRepository;
import me.simpmc.simpmcpunish.util.RateLimitedLogger;

/**
 * Periodic maintenance: marks expired punishments inactive and prunes old
 * history rows according to the retention policy.
 *
 * <p>Retention must keep running even when the expiry sweep fails (for example
 * because the database rejected the UPDATE); {@link #runOnce()} chains the two
 * steps so a failed cleanup never skips pruning.</p>
 */
public final class MaintenanceService {
    private static final long SECONDS_PER_DAY = 86_400L;

    private final PunishmentRepository repository;
    private final MaintenanceSettings settings;
    private final Logger logger;
    private final RateLimitedLogger rateLimitedLog;

    public MaintenanceService(PunishmentRepository repository, MaintenanceSettings settings, Logger logger) {
        this.repository = repository;
        this.settings = settings;
        this.logger = logger;
        this.rateLimitedLog = new RateLimitedLogger(logger, 30_000L);
    }

    /**
     * Runs one maintenance sweep.
     *
     * @return a future that completes after both the expiry sweep and the
     *         retention prune have finished; individual failures are logged and
     *         do not prevent the other step
     */
    public CompletableFuture<Void> runOnce() {
        return this.repository.cleanupExpired().handle((count, error) -> {
            if (error != null) {
                this.rateLimitedLog.warning("cleanup-expired", "清理过期处罚失败", error);
            } else if (count != null && count > 0) {
                this.logger.info("已清理 " + count + " 条过期处罚。");
            }
            // Retention must keep running even when the expiry sweep fails.
            return null;
        }).thenCompose(ignored -> this.pruneOnce());
    }

    /** Runs the retention prune; no-op when retention is disabled. */
    public CompletableFuture<Void> pruneOnce() {
        if (this.settings.retentionDays() <= 0) {
            return CompletableFuture.completedFuture(null);
        }
        Instant olderThan = Instant.now().minusSeconds(this.settings.retentionDays() * SECONDS_PER_DAY);
        return this.repository.pruneInactive(olderThan, this.settings.pruneBatch()).handle((deleted, error) -> {
            if (error != null) {
                this.rateLimitedLog.warning("prune-history", "清理历史处罚记录失败", error);
            } else if (deleted != null && deleted > 0) {
                this.logger.info("已归档清理 " + deleted + " 条历史处罚记录。");
            }
            return null;
        });
    }
}
