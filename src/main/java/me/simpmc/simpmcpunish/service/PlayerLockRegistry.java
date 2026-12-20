package me.simpmc.simpmcpunish.service;

import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Serialises punishment mutations for one target so two concurrent requests
 * cannot both pass the "already active?" check and insert duplicate rows.
 *
 * <p>Each key owns a future chain. A new action starts only after the previous
 * future completed, whatever its outcome. The chain entry is removed exactly
 * once, as soon as the caller-visible result completes, so a failed, null or
 * exceptional action can never wedge later requests.</p>
 */
public final class PlayerLockRegistry {
    private final ConcurrentHashMap<UUID, CompletableFuture<?>> chains = new ConcurrentHashMap<>();

    /**
     * Runs {@code action} after every previously queued action for {@code key}
     * has completed.
     *
     * @param key    serialisation key (normally the target UUID)
     * @param action future producing action; must not return {@code null}
     */
    public <T> CompletableFuture<T> serialize(UUID key, Supplier<CompletableFuture<T>> action) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(action, "action");
        CompletableFuture<T> result = new CompletableFuture<>();
        CompletableFuture<?> marker = new CompletableFuture<>();
        this.chains.compute(key, (ignored, previous) -> {
            CompletableFuture<?> base = previous == null ? CompletableFuture.completedFuture(null) : previous;
            base.whenComplete((value, error) -> this.execute(result, marker, action));
            return marker;
        });
        result.whenComplete((value, error) -> this.chains.remove(key, marker));
        return result;
    }

    /** Number of keys with a queued or running action; useful for diagnostics. */
    public int pending() {
        return this.chains.size();
    }

    private <T> void execute(CompletableFuture<T> result, CompletableFuture<?> marker,
                             Supplier<CompletableFuture<T>> action) {
        CompletableFuture<T> execution;
        try {
            execution = Objects.requireNonNull(action.get(), "per-player action returned null");
        } catch (Throwable failure) {
            result.completeExceptionally(failure);
            marker.complete(null);
            return;
        }
        execution.whenComplete((outcome, failure) -> {
            if (failure != null) {
                result.completeExceptionally(failure);
            } else {
                result.complete(outcome);
            }
            marker.complete(null);
        });
    }
}