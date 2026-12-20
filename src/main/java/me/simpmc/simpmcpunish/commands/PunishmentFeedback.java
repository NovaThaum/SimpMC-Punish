package me.simpmc.simpmcpunish.commands;

import java.util.ArrayList;
import java.util.List;
import me.simpmc.simpmcpunish.SimpMCPunish;
import me.simpmc.simpmcpunish.model.PunishmentType;
import me.simpmc.simpmcpunish.util.MessagesManager;
import me.simpmc.simpmcpunish.util.Placeholder;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/**
 * Renders the configured punishment feedback (broadcast plus success line).
 *
 * <p>Shared by the command layer and the GUI/chat input handlers so a punishment
 * triggered from the menu produces exactly the same staff notification as one
 * triggered from a command.</p>
 */
public final class PunishmentFeedback {

    private PunishmentFeedback() {
    }

    /** Maps a punishment type to its {@code messages.yml} configuration path. */
    public static String configPath(PunishmentType type) {
        return switch (type) {
            case BAN -> "punishments.ban";
            case TEMPBAN -> "punishments.tempban";
            case BANIP -> "punishments.banip";
            case TEMPBANIP -> "punishments.tempbanip";
            case MUTE -> "punishments.mute";
            case TEMPMUTE -> "punishments.tempmute";
            case MUTEIP -> "punishments.muteip";
            case TEMPMUTEIP -> "punishments.tempmuteip";
            case WARN -> "punishments.warn";
            case TEMPWARN -> "punishments.tempwarn";
            case KICK -> "punishments.kick";
        };
    }

    /** Display/storage name of the acting staff member ({@code common.console} for console). */
    public static String staffDisplayName(SimpMCPunish plugin, CommandSender sender) {
        if (sender instanceof Player player) {
            return player.getName();
        }
        String console = plugin.getMessagesManager().raw("common.console", "控制台");
        return console.isBlank() ? sender.getName() : console;
    }

    /**
     * Sends the configured broadcast for {@code configPath} and falls back to its
     * success line when the sender did not receive the broadcast.
     *
     * <p>Call on the sender's thread.</p>
     */
    public static void send(SimpMCPunish plugin, CommandSender sender, String configPath, Placeholder... placeholders) {
        MessagesManager messages = plugin.getMessagesManager();
        boolean notified = false;
        if (messages.getConfig().getBoolean(configPath + ".broadcast.enabled", true)) {
            notified = PunishmentBroadcaster.toStaff(plugin, sender, configPath + ".broadcast.message", placeholders);
        }
        if (!notified) {
            sender.sendMessage(messages.message(configPath + ".success", placeholders));
        }
    }

    /** Convenience: sends the feedback configured for {@code type}. */
    public static void broadcast(SimpMCPunish plugin, CommandSender sender, PunishmentType type, String playerName,
                                 String reason, String ipAddress, long durationMs) {
        send(plugin, sender, configPath(type),
                placeholders(plugin, staffDisplayName(plugin, sender), playerName, reason, ipAddress, durationMs));
    }

    /** Builds the placeholder set used by punishment broadcasts and success lines. */
    public static Placeholder[] placeholders(SimpMCPunish plugin, String staffName, String playerName, String reason,
                                             String ipAddress, long durationMs) {
        MessagesManager messages = plugin.getMessagesManager();
        String cleanReason = reason == null || reason.isBlank()
                ? messages.raw("punishments.no-reason", "未填写原因") : reason;
        List<Placeholder> values = new ArrayList<>(6);
        values.add(Placeholder.of("{staff}", staffName));
        values.add(Placeholder.of("{player}", playerName));
        values.add(Placeholder.of("{reason}", cleanReason));
        values.add(Placeholder.of("{duration}", plugin.getPunishmentManager().durationText().format(durationMs)));
        if (ipAddress != null) {
            values.add(Placeholder.of("{ip}", ipAddress));
        }
        return values.toArray(new Placeholder[0]);
    }
}