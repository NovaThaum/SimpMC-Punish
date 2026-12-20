package me.simpmc.simpmcpunish.commands;

import java.net.InetSocketAddress;
import java.util.UUID;
import me.simpmc.simpmcpunish.SimpMCPunish;
import me.simpmc.simpmcpunish.database.PunishmentDAO;
import me.simpmc.simpmcpunish.manager.PunishmentManager;
import me.simpmc.simpmcpunish.model.Punishment;
import me.simpmc.simpmcpunish.model.PunishmentType;
import me.simpmc.simpmcpunish.scheduler.SchedulerManager;
import me.simpmc.simpmcpunish.service.PunishResult;
import me.simpmc.simpmcpunish.util.DurationText;
import me.simpmc.simpmcpunish.util.MessagesManager;
import me.simpmc.simpmcpunish.util.Placeholder;
import me.simpmc.simpmcpunish.util.TimeUtil;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/**
 * Shared behaviour for the split ACF command classes: thread hops, target
 * validation, duration parsing and staff-only feedback.
 *
 * <p>Every method that sends a component expects to run on the sender's own
 * thread; the helpers here either hop there themselves ({@link #runForSender})
 * or are documented as "call inside a runForSender block".</p>
 */
public abstract class CommandSupport extends co.aikar.commands.BaseCommand {
    /** Number of entries rendered by {@code /banlist}. */
    protected static final int BAN_LIST_PAGE_SIZE = 10;

    protected final SimpMCPunish plugin;

    protected CommandSupport(SimpMCPunish plugin) {
        this.plugin = plugin;
    }

    protected final MessagesManager msg() {
        return this.plugin.getMessagesManager();
    }

    protected final PunishmentManager punishments() {
        return this.plugin.getPunishmentManager();
    }

    protected final SchedulerManager scheduler() {
        return this.plugin.getSchedulerManager();
    }

    protected final DurationText durationText() {
        return this.plugin.getPunishmentManager().durationText();
    }

    // ------------------------------------------------------------------
    // Thread hops
    // ------------------------------------------------------------------

    /** Runs {@code action} on the sender's owning thread (region thread for players). */
    protected final void runForSender(CommandSender sender, Runnable action) {
        if (sender instanceof Player player) {
            this.scheduler().runForEntity(player, action);
        } else {
            this.scheduler().runSync(action);
        }
    }

    /** Renders and sends a single message on the sender's thread. */
    protected final void send(CommandSender sender, String path, Placeholder... placeholders) {
        this.runForSender(sender, () -> sender.sendMessage(this.msg().message(path, placeholders)));
    }

    // ------------------------------------------------------------------
    // Target validation
    // ------------------------------------------------------------------

    /**
     * Resolves and validates a punishment target (existence + bypass protection).
     *
     * @return the check when it passed, {@code null} when the failure was already
     *         reported to the sender
     */
    protected final PunishmentGuards.TargetCheck resolveTarget(CommandSender sender, String targetName) {
        return this.reportFailure(sender, PunishmentGuards.checkTarget(this.plugin, targetName));
    }

    /**
     * Resolves a punishment target, allowing names that never joined the server
     * (vanilla {@code /ban} semantics). Bypass protection still applies.
     */
    protected final PunishmentGuards.TargetCheck resolvePunishTarget(CommandSender sender, String targetName) {
        return this.reportFailure(sender, PunishmentGuards.checkPunishTarget(this.plugin, targetName));
    }

    /**
     * Resolves an existing target without the bypass check, for commands that lift
     * punishments or only read data.
     */
    protected final PunishmentGuards.TargetCheck resolveExistingTarget(CommandSender sender, String targetName) {
        return this.reportFailure(sender, PunishmentGuards.resolveExisting(this.plugin, targetName));
    }

    private PunishmentGuards.TargetCheck reportFailure(CommandSender sender, PunishmentGuards.TargetCheck check) {
        if (check.ok()) {
            return check;
        }
        String name = check.name() == null ? "" : check.name();
        this.send(sender, check.errorKey(), Placeholder.of("{player}", name));
        return null;
    }

    /** Parses a duration, reporting {@code errors.invalid-duration} when invalid. */
    protected final long parseDuration(CommandSender sender, String input) {
        long millis = TimeUtil.parseDurationMillis(input);
        if (millis == TimeUtil.INVALID || millis > TimeUtil.MAX_DURATION_MILLIS) {
            this.send(sender, "errors.invalid-duration");
            return TimeUtil.INVALID;
        }
        return millis;
    }

    // ------------------------------------------------------------------
    // Identity helpers
    // ------------------------------------------------------------------

    protected final UUID staffUuid(CommandSender sender) {
        return sender instanceof Player player ? player.getUniqueId() : null;
    }

    /**
     * Display/storage name of the acting staff member. Console senders are stored
     * as the localised console name so disconnect screens and history never show
     * a raw {@code CONSOLE} string.
     */
    protected final String staffDisplayName(CommandSender sender) {
        return PunishmentFeedback.staffDisplayName(this.plugin, sender);
    }

    /** Returns the stored staff name or the localised console fallback. */
    protected final String staffName(Punishment punishment) {
        String name = punishment.staffName();
        if (name != null && !name.isBlank()) {
            return name;
        }
        return this.msg().raw("common.console", "控制台");
    }

    /** Returns the stored reason or the localised "no reason" fallback. */
    protected final String reasonText(String reason) {
        if (reason != null && !reason.isBlank()) {
            return reason;
        }
        return this.msg().raw("punishments.no-reason", "未填写原因");
    }

    /** Normalises a player supplied IP, returning {@code null} when it cannot be resolved. */
    protected static String ipOf(Player player) {
        if (player == null) {
            return null;
        }
        InetSocketAddress address = player.getAddress();
        if (address == null || address.getAddress() == null) {
            return null;
        }
        return PunishmentDAO.normalizeIp(address.getAddress().getHostAddress());
    }

    // ------------------------------------------------------------------
    // Punishment feedback
    // ------------------------------------------------------------------

    /**
     * Sends the configured broadcast (staff only) and falls back to the per-type
     * success message when the sender did not receive the broadcast himself.
     *
     * <p>Must be called inside a {@link #runForSender} block.</p>
     */
    protected final void sendFeedback(CommandSender sender, String configPath, Placeholder... placeholders) {
        PunishmentFeedback.send(this.plugin, sender, configPath, placeholders);
    }

    /**
     * Sends the punishment feedback for {@code type}, including the target IP for
     * IP-scoped punishments.
     *
     * <p>Must be called inside a {@link #runForSender} block.</p>
     */
    protected final void sendPunishmentFeedback(CommandSender sender, PunishmentType type, String playerName,
                                                String reason, String ipAddress, long durationMs) {
        this.sendFeedback(sender, PunishmentFeedback.configPath(type),
                this.punishmentPlaceholders(sender, playerName, reason, ipAddress, durationMs));
    }

    /**
     * Reports that an equivalent punishment was already active instead of silently
     * re-announcing a punishment that was never created.
     *
     * @return {@code true} when the sender was notified and no success broadcast should follow
     */
    protected final boolean reportAlreadyActive(CommandSender sender, PunishmentType type, String playerName,
                                                PunishResult result) {
        if (result == null || !result.isDuplicate()) {
            return false;
        }
        sender.sendMessage(this.msg().message("punishments.already-active",
                Placeholder.of("{player}", playerName),
                Placeholder.of("{type}", this.msg().typeName(type)),
                Placeholder.of("{expires}", this.durationText().remaining(result.punishment().expiresAt()))));
        return true;
    }

    /** Builds the placeholder set used by punishment broadcasts and success lines. */
    protected final Placeholder[] punishmentPlaceholders(CommandSender sender, String playerName, String reason,
                                                         String ipAddress, long durationMs) {
        return PunishmentFeedback.placeholders(this.plugin, this.staffDisplayName(sender), playerName,
                reason, ipAddress, durationMs);
    }
}
