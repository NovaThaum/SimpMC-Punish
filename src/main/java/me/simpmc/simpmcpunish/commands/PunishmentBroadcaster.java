package me.simpmc.simpmcpunish.commands;

import java.util.List;
import me.simpmc.simpmcpunish.SimpMCPunish;
import me.simpmc.simpmcpunish.scheduler.SchedulerManager;
import me.simpmc.simpmcpunish.util.MessagesManager;
import me.simpmc.simpmcpunish.util.Placeholder;
import net.kyori.adventure.text.Component;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/**
 * Delivers punishment notifications to staff only.
 *
 * <p>The old implementation sent every punishment broadcast to every online
 * player, which leaked target IPs of {@code /banip} to the whole server. Here the
 * component is rendered exactly once and then handed to each recipient on its own
 * region thread; the console always receives a copy.</p>
 */
public final class PunishmentBroadcaster {
    /** Config fallback for {@code notifications.permission}. */
    public static final String DEFAULT_STAFF_PERMISSION = "simpmc-punish.staff";

    private PunishmentBroadcaster() {
    }

    /**
     * Renders {@code path} and sends it to the staff.
     *
     * @return {@code true} when the sending player already received the broadcast
     *         (so the caller does not need to send a separate success message)
     */
    public static boolean toStaff(SimpMCPunish plugin, CommandSender sender, String path, Placeholder... placeholders) {
        return toStaff(plugin, sender, plugin.getMessagesManager().message(path, placeholders));
    }

    /**
     * Sends an already rendered message body (with the plugin prefix) to staff.
     */
    public static boolean toStaff(SimpMCPunish plugin, CommandSender sender, Component body) {
        MessagesManager messages = plugin.getMessagesManager();
        Component message = messages.prefix().append(body == null ? Component.empty() : body);
        String permission = plugin.getConfig().getString("notifications.permission", DEFAULT_STAFF_PERMISSION);
        SchedulerManager scheduler = plugin.getSchedulerManager();
        boolean senderNotified = false;
        List<Player> recipients = List.copyOf(plugin.getServer().getOnlinePlayers());
        for (Player player : recipients) {
            if (!player.hasPermission(permission)) {
                continue;
            }
            if (sender instanceof Player staff && staff.getUniqueId().equals(player.getUniqueId())) {
                senderNotified = true;
            }
            scheduler.runForEntity(player, () -> player.sendMessage(message));
        }
        scheduler.runSync(() -> plugin.getServer().getConsoleSender().sendMessage(message));
        // Console senders are always "notified" by the console copy above.
        return senderNotified || !(sender instanceof Player);
    }
}