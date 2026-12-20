package me.simpmc.simpmcpunish.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Logger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Retention and failure-isolation tests for {@link MaintenanceService}. */
class MaintenanceServiceTest {
    private static final Logger LOGGER = Logger.getLogger("SimpMC-Punish-Test");

    private FakePunishmentRepository repository;
    private MaintenanceService service;

    @BeforeEach
    void setUp() {
        this.repository = new FakePunishmentRepository();
        this.service = new MaintenanceService(this.repository, new MaintenanceSettings(30, 60, 500), LOGGER);
    }

    @Test
    void runOncePrunesEvenWhenCleanupFails() {
        this.repository.cleanupFuture = CompletableFuture.failedFuture(new IllegalStateException("db down"));
        this.repository.pruneResult = 3;

        this.service.runOnce().join();

        assertEquals(1, this.repository.cleanupCalls);
        assertEquals(1, this.repository.pruneLimits.size(), "retention must still run after a failed cleanup");
        assertEquals(500, this.repository.pruneLimits.get(0));
        long ageSeconds = Duration.between(this.repository.pruneOlderThan.get(0), Instant.now()).toSeconds();
        assertTrue(Math.abs(ageSeconds - 30L * 86_400L) <= 5L, "prune cutoff must be retention-days old");
    }

    @Test
    void runOnceCompletesWhenPruningFails() {
        this.repository.cleanupResult = 2;
        this.repository.pruneFuture = CompletableFuture.failedFuture(new IllegalStateException("archive down"));

        this.service.runOnce().join();

        assertEquals(1, this.repository.pruneLimits.size());
    }

    @Test
    void disabledRetentionSkipsPruning() {
        MaintenanceService disabled = new MaintenanceService(this.repository,
                new MaintenanceSettings(0, 60, 500), LOGGER);

        disabled.runOnce().join();

        assertEquals(1, this.repository.cleanupCalls);
        assertTrue(this.repository.pruneOlderThan.isEmpty());
    }

    @Test
    void pruneOnceIsANoOpWhenRetentionIsDisabled() {
        MaintenanceService disabled = new MaintenanceService(this.repository,
                new MaintenanceSettings(0, 60, 500), LOGGER);

        disabled.pruneOnce().join();

        assertTrue(this.repository.pruneOlderThan.isEmpty());
    }
}