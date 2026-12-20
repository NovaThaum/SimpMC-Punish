package me.simpmc.simpmcpunish.model;

import java.time.Instant;
import java.util.UUID;

/**
 * Immutable punishment record.
 *
 * <p>Every field mirrors one column of the {@code punishments} table. A record
 * makes it impossible for a cached instance to be mutated after it was handed
 * to another thread, which previously allowed a cached punishment to be marked
 * as "duplicate" (a request-scoped flag) by a concurrent create call.</p>
 *
 * <p>New rows are created through {@link #create} and receive their generated id
 * through {@link #withId}; removal metadata is stored on the row itself, so a
 * lifted punishment is represented by an inactive record with the removal
 * fields filled in.</p>
 */
public record Punishment(
        int id,
        UUID targetUuid,
        String targetName,
        String targetIp,
        UUID staffUuid,
        String staffName,
        PunishmentType type,
        String reason,
        String sourceCommand,
        Instant createdAt,
        Instant expiresAt,
        boolean active,
        UUID removedByUuid,
        String removedByName,
        Instant removedAt,
        String removeReason) {

    /**
     * Stable machine-readable marker written by the expiry sweep.
     *
     * <p>Records that reached their duration are marked inactive but are never
     * deleted by retention cleanup; the marker lets queries tell "expired" apart
     * from "removed by staff".</p>
     */
    public static final String SYSTEM_EXPIRED_REASON = "system:expired";

    /** Creates a new, still active punishment without any removal metadata. */
    public static Punishment create(UUID targetUuid, String targetName, String targetIp, UUID staffUuid,
                                    String staffName, PunishmentType type, String reason, String sourceCommand,
                                    Instant createdAt, Instant expiresAt) {
        return new Punishment(0, targetUuid, targetName, targetIp, staffUuid, staffName, type, reason, sourceCommand,
                createdAt, expiresAt, true, null, null, null, null);
    }

    /** Returns a copy with the database generated id. */
    public Punishment withId(int id) {
        return new Punishment(id, this.targetUuid, this.targetName, this.targetIp, this.staffUuid, this.staffName,
                this.type, this.reason, this.sourceCommand, this.createdAt, this.expiresAt, this.active,
                this.removedByUuid, this.removedByName, this.removedAt, this.removeReason);
    }

    /** Returns a copy with a different active flag (used by the kick row which is stored inactive). */
    public Punishment withActive(boolean active) {
        return new Punishment(this.id, this.targetUuid, this.targetName, this.targetIp, this.staffUuid, this.staffName,
                this.type, this.reason, this.sourceCommand, this.createdAt, this.expiresAt, active,
                this.removedByUuid, this.removedByName, this.removedAt, this.removeReason);
    }

    public boolean isPermanent() {
        return this.expiresAt == null;
    }

    public boolean isExpired(Instant now) {
        return this.expiresAt != null && now.isAfter(this.expiresAt);
    }

    public boolean isExpired() {
        return this.isExpired(Instant.now());
    }

    /** True when this record was deactivated by the expiry sweep rather than by staff. */
    public boolean isAutoExpired() {
        return SYSTEM_EXPIRED_REASON.equals(this.removeReason);
    }

    @Override
    public String toString() {
        return "处罚记录{编号=" + this.id + ", 目标玩家='" + this.targetName + "', 类型=" + this.type
                + ", 原因='" + this.reason + "', 生效=" + this.active + ", 到期时间=" + this.expiresAt + "}";
    }
}
