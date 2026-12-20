package me.simpmc.simpmcpunish.listeners;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.papermc.paper.event.player.AsyncChatEvent;
import java.net.InetSocketAddress;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import me.simpmc.simpmcpunish.SimpMCPunish;
import me.simpmc.simpmcpunish.database.PunishmentDAO;
import me.simpmc.simpmcpunish.model.Punishment;
import me.simpmc.simpmcpunish.util.Placeholder;
import me.simpmc.simpmcpunish.util.RateLimitedLogger;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;

/**
 * Blocks chat from muted players.
 *
 * <p>If the mute state cannot be read in time the message is cancelled by
 * default ({@code behavior.block-chat-on-database-error}) so a database outage
 * cannot be used to bypass a mute. The UUID and IP checks run concurrently under
 * a single timeout budget, and repeated failures are rate limited in the log.</p>
 */
public class PlayerChatListener implements Listener {
    private final SimpMCPunish plugin;
    private final RateLimitedLogger rateLimitedLog;
    /** Suppresses repeated block notices so a spammer does not get one message per line. */
    private final Cache<UUID, Boolean> noticeCooldown = Caffeine.newBuilder()
            .maximumSize(4096)
            .expireAfterWrite(5L, TimeUnit.SECONDS)
            .build();

    private volatile String bypassPermission = "simpmc-punish.bypass";
    private volatile long timeoutMillis = 1000L;
    private volatile boolean blockOnDatabaseError = true;

    public PlayerChatListener(SimpMCPunish plugin) {
        this.plugin = plugin;
        this.rateLimitedLog = new RateLimitedLogger(plugin.getLogger(), 30_000L);
        this.reloadSettings();
    }

    /** Re-reads the mutable settings; called from {@code /simpunish reload}. */
    public void reloadSettings() {
        this.bypassPermission = this.plugin.getConfig().getString("bypass.permission", "simpmc-punish.bypass");
        this.timeoutMillis = Math.max(100L, this.plugin.getConfig().getLong("cache.mute-check-timeout-ms", 1000L));
        this.blockOnDatabaseError = this.plugin.getConfig().getBoolean("behavior.block-chat-on-database-error", true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onAsyncChat(AsyncChatEvent event) {
        Player player = event.getPlayer();
        if (player.hasPermission(this.bypassPermission)) {
            return;
        }
        UUID uuid = player.getUniqueId();
        String ipAddress = normalizeIp(player.getAddress());

        Optional<Punishment> activeMute = this.loadMute(uuid, ipAddress);
        if (activeMute == null) {
            // Database failure and fail-closed is configured.
            event.setCancelled(true);
            event.viewers().clear();
            return;
        }
        if (activeMute.isEmpty()) {
            return;
        }
        event.setCancelled(true);
        event.viewers().clear();
        this.sendMuteNotice(player, activeMute.get());
    }

    /**
     * @return the mute state, {@link Optional#empty()} when not muted, or
     *         {@code null} when the state could not be determined and chat must
     *         be blocked according to the configuration
     */
    private Optional<Punishment> loadMute(UUID uuid, String ipAddress) {
        try {
            CompletableFuture<Optional<Punishment>> uuidFuture = this.plugin.getPunishmentManager().getActiveMute(uuid);
            CompletableFuture<Optional<Punishment>> ipFuture = ipAddress == null
                    ? CompletableFuture.completedFuture(Optional.empty())
                    : this.plugin.getPunishmentManager().getActiveIpMute(ipAddress);
            // One timeout budget for both lookups instead of two sequential waits.
            CompletableFuture.allOf(uuidFuture, ipFuture).get(this.timeoutMillis, TimeUnit.MILLISECONDS);
            Optional<Punishment> uuidMute = active(uuidFuture);
            if (uuidMute.isPresent()) {
                return uuidMute;
            }
            Optional<Punishment> ipMute = active(ipFuture);
            if (ipMute.isPresent()) {
                return ipMute;
            }
            return Optional.empty();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return this.onFailure("读取禁言状态被中断", interrupted);
        } catch (ExecutionException | TimeoutException exception) {
            return this.onFailure("读取禁言状态失败", exception);
        }
    }

    private static Optional<Punishment> active(CompletableFuture<Optional<Punishment>> future) {
        Optional<Punishment> value = future.getNow(Optional.empty());
        if (value == null || value.isEmpty() || value.get().isExpired()) {
            return Optional.empty();
        }
        return value;
    }

    private Optional<Punishment> onFailure(String message, Exception exception) {
        this.rateLimitedLog.warning("chat-mute-check", message, exception);
        if (this.blockOnDatabaseError) {
            return null;
        }
        return Optional.empty();
    }

    private void sendMuteNotice(Player player, Punishment punishment) {
        if (this.noticeCooldown.asMap().putIfAbsent(player.getUniqueId(), Boolean.TRUE) != null) {
            return;
        }
        var message = this.plugin.getMessagesManager().message("punishments.mute.blocked",
                Placeholder.of("{reason}", punishment.reason()),
                Placeholder.of("{expires}", this.plugin.getPunishmentManager().durationText()
                        .remaining(punishment.expiresAt())),
                Placeholder.of("{player}", punishment.targetName() == null ? player.getName() : punishment.targetName()),
                Placeholder.of("{staff}", punishment.staffName()));
        this.plugin.getSchedulerManager().runForEntity(player, () -> player.sendMessage(message));
    }

    private static String normalizeIp(InetSocketAddress address) {
        if (address == null || address.getAddress() == null) {
            return null;
        }
        return PunishmentDAO.normalizeIp(address.getAddress().getHostAddress());
    }
}
