package me.simpmc.simpmcpunish.service;

import java.util.Objects;
import me.simpmc.simpmcpunish.model.Punishment;

/**
 * Outcome of a punishment create request.
 *
 * <p>{@code created} is {@code false} when an equivalent punishment of the same
 * family (ban/mute) was already active and the existing row was reused instead
 * of inserting a duplicate; callers report {@code punishments.already-active}
 * in that case.</p>
 */
public record PunishResult(Punishment punishment, boolean created) {

    public PunishResult {
        Objects.requireNonNull(punishment, "punishment");
    }

    public boolean isDuplicate() {
        return !this.created;
    }
}