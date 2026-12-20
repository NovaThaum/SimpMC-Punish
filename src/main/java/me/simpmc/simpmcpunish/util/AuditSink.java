package me.simpmc.simpmcpunish.util;

/**
 * Minimal audit-trail sink used by the service layer.
 *
 * <p>Keeping this as an interface lets the business logic record administrative
 * actions without knowing anything about files, executors or the plugin data
 * folder. The production implementation is {@link AuditLog}; tests can use
 * {@link #noop()} or a recording lambda.</p>
 */
@FunctionalInterface
public interface AuditSink {

    /**
     * Records one audit event.
     *
     * <p>Implementations must never throw and must never block the caller: an
     * audit failure must not be able to break a punishment.</p>
     *
     * @param actor  display name of the acting staff member (or {@code system})
     * @param action stable action id, for example {@code punishment.create}
     * @param target affected target, for example {@code Alice(uuid)}
     * @param detail free-form detail, for example {@code type=BAN, reason=hack}
     */
    void record(String actor, String action, String target, String detail);

    /** A sink that silently discards every event. */
    static AuditSink noop() {
        return (actor, action, target, detail) -> {
            // Deliberately empty.
        };
    }
}