package me.simpmc.simpmcpunish.commands;

import java.util.UUID;
import me.simpmc.simpmcpunish.SimpMCPunish;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

/**
 * Single decision point that answers "may this sender punish that target?".
 *
 * <p>Every punishment path goes through this class: ACF commands, the GUI
 * reason/duration handlers and the configurable escalation commands. Keeping the
 * check in one place makes it impossible to punish a bypass-protected or unknown
 * player through a path that forgot the check.</p>
 *
 * <p>The Bukkit lookups live in {@link #checkTarget(SimpMCPunish, String)} and
 * friends, while the actual rules are implemented in the side-effect free
 * {@link #evaluate(TargetSnapshot, boolean)} so they can be unit tested without a
 * running server.</p>
 */
public final class PunishmentGuards {
    /** Config fallback for {@code bypass.permission}. */
    public static final String DEFAULT_BYPASS_PERMISSION = "simpmc-punish.bypass";

    /** Hard limit for player supplied reasons (chat input and command arguments). */
    public static final int MAX_REASON_LENGTH = 200;

    /** Possible outcomes of a target check. */
    public enum Status {
        /** The target exists and is not bypass protected. */
        OK,
        /** The target never played on this server (or the input is blank). */
        UNKNOWN_PLAYER,
        /** The target holds the configured bypass permission (or is an OP while offline). */
        BYPASS_PROTECTED
    }

    /**
     * Immutable snapshot of the facts required for the decision. Deliberately
     * free of Bukkit types so tests can build one directly.
     */
    public record TargetSnapshot(UUID uuid, String name, boolean online, boolean playedBefore, boolean bypassProtected) {
    }

    /** Result of a target check, including the message key to report on failure. */
    public record TargetCheck(Status status, UUID uuid, String name, boolean online) {

        public boolean ok() {
            return this.status == Status.OK;
        }

        /** Returns the {@code messages.yml} key describing the rejection, or an empty string. */
        public String errorKey() {
            return switch (this.status) {
                case OK -> "";
                case UNKNOWN_PLAYER -> "errors.player-not-found";
                case BYPASS_PROTECTED -> "errors.cannot-punish";
            };
        }
    }

    private PunishmentGuards() {
    }

    /**
     * Pure decision function.
     *
     * @param snapshot       the target facts, {@code null} means "unknown player"
     * @param enforceBypass  {@code false} for actions that lift punishments
     *                       (unban/unmute/history) where bypass must not block
     */
    public static TargetCheck evaluate(TargetSnapshot snapshot, boolean enforceBypass) {
        return evaluate(snapshot, enforceBypass, true);
    }

    /**
     * Pure decision function.
     *
     * @param snapshot            the target facts, {@code null} means "unknown player"
     * @param enforceBypass       {@code false} for actions that lift punishments
     * @param requirePlayedBefore {@code false} for punishment creation, which allows
     *                            pre-banning a name that never joined this server
     */
    public static TargetCheck evaluate(TargetSnapshot snapshot, boolean enforceBypass, boolean requirePlayedBefore) {
        if (snapshot == null || snapshot.uuid() == null) {
            return new TargetCheck(Status.UNKNOWN_PLAYER, null, null, false);
        }
        if (requirePlayedBefore && !snapshot.online() && !snapshot.playedBefore()) {
            return new TargetCheck(Status.UNKNOWN_PLAYER, snapshot.uuid(), snapshot.name(), false);
        }
        if (enforceBypass && snapshot.bypassProtected()) {
            return new TargetCheck(Status.BYPASS_PROTECTED, snapshot.uuid(), snapshot.name(), snapshot.online());
        }
        return new TargetCheck(Status.OK, snapshot.uuid(), snapshot.name(), snapshot.online());
    }

    /** Resolves a name/UUID input and enforces existence plus the bypass permission. */
    public static TargetCheck checkTarget(SimpMCPunish plugin, String targetName) {
        return check(plugin, targetName, true, true);
    }

    /**
     * Resolves a punishment target. Unlike {@link #checkTarget(SimpMCPunish, String)}
     * this allows a name that never joined the server, matching vanilla
     * {@code /ban}: admins must be able to pre-ban a known name or UUID.
     */
    public static TargetCheck checkPunishTarget(SimpMCPunish plugin, String targetName) {
        return check(plugin, targetName, true, false);
    }

    /**
     * Resolves an existing player without applying the bypass protection. Used by
     * commands that lift punishments or only read data.
     */
    public static TargetCheck resolveExisting(SimpMCPunish plugin, String targetName) {
        return check(plugin, targetName, false, true);
    }

    /** Checks an already resolved target (GUI paths). */
    public static TargetCheck checkTarget(SimpMCPunish plugin, OfflinePlayer target) {
        return evaluate(snapshot(plugin, target), true);
    }

    /** Convenience wrapper used by the GUI and the chat input handlers. */
    public static boolean canPunish(SimpMCPunish plugin, OfflinePlayer target) {
        return checkTarget(plugin, target).ok();
    }

    private static TargetCheck check(SimpMCPunish plugin, String targetName, boolean enforceBypass,
                                     boolean requirePlayedBefore) {
        if (targetName == null || targetName.isBlank()) {
            return new TargetCheck(Status.UNKNOWN_PLAYER, null, null, false);
        }
        String input = targetName.trim();
        UUID uuid = parseUuid(input);
        OfflinePlayer target = uuid != null ? Bukkit.getOfflinePlayer(uuid) : Bukkit.getOfflinePlayer(input);
        return evaluate(snapshot(plugin, target), enforceBypass, requirePlayedBefore);
    }

    private static UUID parseUuid(String input) {
        try {
            return UUID.fromString(input);
        } catch (IllegalArgumentException notAUuid) {
            return null;
        }
    }

    private static TargetSnapshot snapshot(SimpMCPunish plugin, OfflinePlayer target) {
        if (target == null) {
            return null;
        }
        UUID uuid = target.getUniqueId();
        Player online = target.getPlayer();
        boolean isOnline = online != null && online.isOnline();
        String bypassPermission = plugin.getConfig().getString("bypass.permission", DEFAULT_BYPASS_PERMISSION);
        boolean bypassProtected = isOnline
                ? online.hasPermission(bypassPermission)
                : target.isOp();
        String name = target.getName();
        if (name == null || name.isBlank()) {
            name = uuid.toString();
        }
        return new TargetSnapshot(uuid, name, isOnline, target.hasPlayedBefore(), bypassProtected);
    }

    /** Trims a player supplied reason and caps it at {@link #MAX_REASON_LENGTH} characters. */
    public static String trimReason(String reason) {
        if (reason == null) {
            return null;
        }
        String trimmed = reason.trim();
        if (trimmed.length() <= MAX_REASON_LENGTH) {
            return trimmed;
        }
        String truncated = trimmed.substring(0, MAX_REASON_LENGTH).trim();
        return truncateSafely(truncated);
    }

    private static String truncateSafely(String value) {
        if (value.isEmpty()) {
            return value;
        }
        // Never end in the middle of a surrogate pair (emoji nick names/reasons).
        char last = value.charAt(value.length() - 1);
        if (Character.isHighSurrogate(last)) {
            return value.substring(0, value.length() - 1);
        }
        return value;
    }

}
