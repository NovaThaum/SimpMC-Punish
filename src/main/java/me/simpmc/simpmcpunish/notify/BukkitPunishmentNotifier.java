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
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

/**
 * Bukkit side of the punishment service.
 *
 * <p>Owns every server interaction: disconnect screens, kicks, mute/warning
 * notices, scheduling and the short-lived leave-message suppression flag. Since
 * Spigot 1.8.8 has no Adventure, every screen is a legacy {@code '§'} string
 * rendered from {@code messages.yml}. The service layer calls this through
 * {@link PunishmentNotifier}.</p>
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
        String message = this.buildDisconnectMessage(punishment.targetName(), punishment.staffName(),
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
        String message = this.messages.message("punishments.warn.notify",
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
        String screen = this.buildDisconnectMessage(punishment.targetName(), punishment.staffName(),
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
     * <p>1.8 clients cannot render the vanilla translatable ban screens through
     * {@code disallow(String)}/{@code kickPlayer(String)}, so every type uses a
     * configurable {@code messages.yml} screen instead.</p>
     */
    public String buildDisconnectMessage(String playerName, String staffName, PunishmentType type,
                                         String reason, Instant expiresAt) {
        String safeReason = reason == null || reason.isBlank()
                ? this.messages.raw("punishments.no-reason", "未填写原因") : reason;
        return this.messages.message(screenPath(type),
                Placeholder.of("{player}", playerName),
                Placeholder.of("{staff}", staffName == null ? SYSTEM_STAFF : staffName),
                Placeholder.of("{reason}", safeReason),
                Placeholder.of("{expires}", this.durationText.remaining(expiresAt)));
    }

    /** Maps a punishment type to the {@code messages.yml} screen key. */
    private static String screenPath(PunishmentType type) {
        return switch (type) {
            case BAN -> "punishments.ban.screen";
            case TEMPBAN -> "punishments.tempban.screen";
            case BANIP -> "punishments.banip.screen";
            case TEMPBANIP -> "punishments.tempbanip.screen";
            case MUTE -> "punishments.mute.screen";
            case TEMPMUTE -> "punishments.tempmute.screen";
            case MUTEIP -> "punishments.muteip.screen";
            case TEMPMUTEIP -> "punishments.tempmuteip.screen";
            // Warnings never reach a disconnect screen; reuse the warning notice so
            // an accidental call still renders a sensible message.
            case WARN, TEMPWARN -> "punishments.warn.notify";
            case KICK -> "punishments.kick.screen";
        };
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
        String screen = this.buildDisconnectMessage(punishment.targetName(), punishment.staffName(),
                punishment.type(), punishment.reason(), punishment.expiresAt());
        this.plugin.getSchedulerManager().runSync(() -> {
            Player target = this.findOnlinePlayer(targetUuid);
            if (target != null) {
                this.kickPlayer(targetUuid, screen);
            }
        });
    }

    private void kickPlayer(UUID targetUuid, String screen) {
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
                target.kickPlayer(screen);
            });
        });
    }

    private Player findOnlinePlayer(UUID targetUuid) {
        Player player = Bukkit.getPlayer(targetUuid);
        return player != null && player.isOnline() ? player : null;
    }
}
