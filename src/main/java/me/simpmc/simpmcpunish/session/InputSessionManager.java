package me.simpmc.simpmcpunish.session;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import me.simpmc.simpmcpunish.SimpMCPunish;

/**
 * Keeps at most one pending chat input prompt per player.
 *
 * <p>Starting a new prompt cancels the previous one, which prevents a single
 * chat line from being consumed by two stale listeners (and punishing the wrong
 * player).</p>
 */
public final class InputSessionManager {
    private final SimpMCPunish plugin;
    private final Map<UUID, ChatInputSession> sessions = new ConcurrentHashMap<>();

    public InputSessionManager(SimpMCPunish plugin) {
        this.plugin = plugin;
    }

    /** Registers a prompt, cancelling any prompt the player already had. */
    public void register(UUID playerUuid, ChatInputSession session) {
        ChatInputSession previous = this.sessions.get(playerUuid);
        if (previous != null && previous != session) {
            // Cancel before the new prompt becomes visible to chat handling. The old
            // session "owns" the player until this returns, so no chat line can be
            // consumed twice or applied to the previous target.
            previous.cancel();
        }
        this.sessions.put(playerUuid, session);
    }

    /** Removes the session only when it is still the registered one. */
    public void unregister(UUID playerUuid, ChatInputSession session) {
        this.sessions.remove(playerUuid, session);
    }

    public boolean hasSession(UUID playerUuid) {
        return this.sessions.containsKey(playerUuid);
    }

    /** Returns the currently registered session for {@code playerUuid}, if any. */
    public ChatInputSession current(UUID playerUuid) {
        return this.sessions.get(playerUuid);
    }

    /** Number of players with a pending chat input prompt (diagnostics). */
    public int size() {
        return this.sessions.size();
    }

    /** Cancels every pending prompt (plugin disable / reload). */
    public void cancelAll() {
        for (ChatInputSession session : this.sessions.values()) {
            try {
                session.cancel();
            } catch (RuntimeException exception) {
                this.plugin.getLogger().log(java.util.logging.Level.WARNING, "取消输入会话失败", exception);
            }
        }
        this.sessions.clear();
    }
}
