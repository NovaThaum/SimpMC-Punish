package me.simpmc.simpmcpunish.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/** Ordering, exception and cleanup guarantees of {@link PlayerLockRegistry}. */
class PlayerLockRegistryTest {
    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-000000000001");

    private final PlayerLockRegistry locks = new PlayerLockRegistry();

    @Test
    void serializesActionsForTheSameKey() throws Exception {
        List<String> events = new CopyOnWriteArrayList<>();
        CompletableFuture<String> gate = new CompletableFuture<>();
        CompletableFuture<String> first = this.locks.serialize(PLAYER, () -> {
            events.add("first-started");
            return gate;
        });
        CompletableFuture<String> second = this.locks.serialize(PLAYER, () -> {
            events.add("second-started");
            return CompletableFuture.completedFuture("second");
        });

        assertEquals(List.of("first-started"), events, "the second action must wait for the first");
        assertEquals(1, this.locks.pending());

        gate.complete("first");

        assertEquals("first", first.get(1, TimeUnit.SECONDS));
        assertEquals("second", second.get(1, TimeUnit.SECONDS));
        assertEquals(List.of("first-started", "second-started"), events);
        assertEquals(0, this.locks.pending());
    }

    @Test
    void runsActionsForDifferentKeysWithoutWaiting() throws Exception {
        UUID other = UUID.fromString("00000000-0000-0000-0000-000000000002");
        CompletableFuture<String> gate = new CompletableFuture<>();
        CompletableFuture<String> blocked = this.locks.serialize(PLAYER, () -> gate);
        CompletableFuture<String> independent = this.locks.serialize(other,
                () -> CompletableFuture.completedFuture("other"));

        assertEquals("other", independent.get(1, TimeUnit.SECONDS));
        assertEquals(1, this.locks.pending(), "only the blocked key still owns a chain entry");

        gate.complete("first");
        assertEquals("first", blocked.get(1, TimeUnit.SECONDS));
        assertEquals(0, this.locks.pending());
    }

    @Test
    void propagatesFailuresButKeepsTheChainAlive() throws Exception {
        CompletableFuture<String> failing = new CompletableFuture<>();
        CompletableFuture<String> first = this.locks.serialize(PLAYER, () -> failing);
        CompletableFuture<String> second = this.locks.serialize(PLAYER,
                () -> CompletableFuture.completedFuture("second"));

        failing.completeExceptionally(new IllegalStateException("boom"));

        ExecutionException failure = assertThrows(ExecutionException.class,
                () -> first.get(1, TimeUnit.SECONDS));
        assertInstanceOf(IllegalStateException.class, failure.getCause());
        assertEquals("second", second.get(1, TimeUnit.SECONDS));
        assertEquals(0, this.locks.pending());
    }

    @Test
    void nullActionFutureDoesNotWedgeTheChain() throws Exception {
        CompletableFuture<String> broken = this.locks.serialize(PLAYER, () -> null);
        CompletableFuture<String> next = this.locks.serialize(PLAYER,
                () -> CompletableFuture.completedFuture("next"));

        ExecutionException failure = assertThrows(ExecutionException.class,
                () -> broken.get(1, TimeUnit.SECONDS));
        assertInstanceOf(NullPointerException.class, failure.getCause());
        assertEquals("next", next.get(1, TimeUnit.SECONDS));
        assertEquals(0, this.locks.pending());
    }

    @Test
    void throwingSupplierDoesNotWedgeTheChain() throws Exception {
        CompletableFuture<String> broken = this.locks.serialize(PLAYER, () -> {
            throw new IllegalStateException("synchronous failure");
        });
        CompletableFuture<String> next = this.locks.serialize(PLAYER,
                () -> CompletableFuture.completedFuture("next"));

        assertThrows(ExecutionException.class, () -> broken.get(1, TimeUnit.SECONDS));
        assertEquals("next", next.get(1, TimeUnit.SECONDS));
        assertEquals(0, this.locks.pending());
    }

    @Test
    void pendingReturnsToZeroForSynchronouslyCompletedActions() throws Exception {
        CompletableFuture<String> result = this.locks.serialize(PLAYER,
                () -> CompletableFuture.completedFuture("done"));

        assertEquals("done", result.get(1, TimeUnit.SECONDS));
        assertEquals(0, this.locks.pending());
    }
}
