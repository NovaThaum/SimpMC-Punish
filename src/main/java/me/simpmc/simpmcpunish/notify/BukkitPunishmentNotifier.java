package me.simpmc.simpmcpunish.notify;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import me.simpmc.simpmcpunish.SimpMCPunish;
import me.simpmc.simpmcpunish.model.Punishment;
import me.simpmc.simpmcpunish.model.PunishmentType;
import me.simpmc.simpmcpunish.service.PunishmentNotifier;
import me.simpmc.simpmcpunish.util.DurationText;
import me.simpmc.simpmcpunish.util.MessagesManager;
import me.simpmc.simpmcpunish.util.Placeholder;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

/**
 * Bukkit/Adventure side of the punishment service.
 *
 * <p>Owns every server interaction: disconnect screens, kicks, mute/warning
 * notices, Folia-safe scheduling and the short-lived leave-message suppression
 * flag. The service layer calls this through {@link PunishmentNotifier}.</p>
 */
public final class BukkitPunishmentNotifier implements PunishmentNotifier {
    private static final String SYSTEM_STAFF = "控制台";

    private final SimpMCPunish plugin;
    private final MessagesManager messages;
    private final DurationText durationText;
    private final Cache<UUID, Boolean> leaveMessageSuppression = Caffeine.newBuilder()
            .maximumSize(4096)
            .expireAfterWrite(30L, TimeUnit.SECONDS)
            .build();

    public BukkitPunishmentNotifier(SimpMCPunish plugin, MessagesManager messages, DurationText durationText) {
        this.plugin = plugin;
        this.messages = messages;
        this.durationText = durationText;
    }

    @Override
    public boolean isOnline(UUID playerUuid) {
        return this.findOnlinePlayer(playerUuid) != null;
    }

    @Override
    public void created(Punishment punishment) {
        this.kickIfOnline(punishment);
    }

    @Override
    public void muted(Punishment punishment) {
        UUID targetUuid = punishment.targetUuid();
        Component message = this.buildDisconnectMessage(punishment.targetName(), punishment.staffName(),
                punishment.type(), punishment.reason(), punishment.expiresAt());
        this.plugin.getSchedulerManager().runSync(() -> {
            Player target = this.findOnlinePlayer(targetUuid);
            if (target != null) {
                this.plugin.getSchedulerManager().runForEntity(target, () -> target.sendMessage(message));
            }
        });
    }

    @Override
    public void warned(Punishment punishment) {
        UUID targetUuid = punishment.targetUuid();
        Component message = this.messages.message("punishments.warn.notify",
                Placeholder.of("{staff}", punishment.staffName() == null ? SYSTEM_STAFF : punishment.staffName()),
                Placeholder.of("{reason}", punishment.reason()),
                Placeholder.of("{expires}", this.durationText.remaining(punishment.expiresAt())));
        this.plugin.getSchedulerManager().runSync(() -> {
            Player target = this.findOnlinePlayer(targetUuid);
            if (target != null) {
                this.plugin.getSchedulerManager().runForEntity(target, () -> target.sendMessage(message));
            }
        });
    }

    @Override
    public void kicked(Punishment punishment) {
        Component screen = this.buildDisconnectMessage(punishment.targetName(), punishment.staffName(),
                punishment.type(), punishment.reason(), punishment.expiresAt());
        this.kickPlayer(punishment.targetUuid(), screen);
    }

    @Override
    public boolean consumeKickLeaveMessageSuppression(UUID playerUuid) {
        return this.leaveMessageSuppression.asMap().remove(playerUuid) != null;
    }

    @Override
    public int leaveMessageSuppressionSize() {
        return (int) this.leaveMessageSuppression.estimatedSize();
    }

    /**
     * Builds the disconnect/notice screen for {@code type}.
     *
     * <p>Bans use the vanilla translatable keys so the client renders its own
     * layout; mutes and kicks use the configured messages.</p>
     */
    public Component buildDisconnectMessage(String playerName, String staffName, PunishmentType type,
                                            String reason, Instant expiresAt) {
        String safeReason = reason == null || reason.isBlank()
                ? this.messages.raw("punishments.no-reason", "未填写原因") : reason;
        if (type == PunishmentType.KICK) {
            return this.messages.message("punishments.kick.screen",
                    Placeholder.of("{player}", playerName),
                    Placeholder.of("{staff}", staffName == null ? SYSTEM_STAFF : staffName),
                    Placeholder.of("{reason}", safeReason));
        }
        if (!type.preventsLogin()) {
            return this.messages.message("punishments.mute.applied",
                    Placeholder.of("{staff}", staffName == null ? SYSTEM_STAFF : staffName),
                    Placeholder.of("{reason}", safeReason),
                    Placeholder.of("{expires}", this.durationText.remaining(expiresAt)));
        }
        String keyPrefix = type.isIpBan() ? "multiplayer.disconnect.banned_ip" : "multiplayer.disconnect.banned";
        Component result = Component.translatable(keyPrefix + ".reason", Component.text(safeReason));
        if (expiresAt != null) {
            result = result.append(Component.translatable(keyPrefix + ".expiration",
                    Component.text(this.durationText.banDate(expiresAt))));
        }
        return result;
    }

    /** Resolves the offline player name without blocking the calling thread. */
    public String resolveName(UUID uuid) {
        if (uuid == null) {
            return SYSTEM_STAFF;
        }
        OfflinePlayer offline = Bukkit.getOfflinePlayer(uuid);
        String name = offline.getName();
        return name == null ? uuid.toString() : name;
    }

    private void kickIfOnline(Punishment punishment) {
        UUID targetUuid = punishment.targetUuid();
        Component screen = this.buildDisconnectMessage(punishment.targetName(), punishment.staffName(),
                punishment.type(), punishment.reason(), punishment.expiresAt());
        this.plugin.getSchedulerManager().runSync(() -> {
            Player target = this.findOnlinePlayer(targetUuid);
            if (target != null) {
                this.kickPlayer(targetUuid, screen);
            }
        });
    }

    private void kickPlayer(UUID targetUuid, Component screen) {
        this.plugin.getSchedulerManager().runSync(() -> {
            Player target = this.findOnlinePlayer(targetUuid);
            if (target == null) {
                return;
            }
            this.plugin.getSchedulerManager().runForEntity(target, () -> {
                if (!target.isOnline()) {
                    return;
                }
                this.leaveMessageSuppression.put(targetUuid, Boolean.TRUE);
                target.kick(screen);
            });
        });
    }

    private Player findOnlinePlayer(UUID targetUuid) {
        Player player = Bukkit.getPlayer(targetUuid);
        return player != null && player.isOnline() ? player : null;
    }
}
