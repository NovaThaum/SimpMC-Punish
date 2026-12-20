package me.simpmc.simpmcpunish.listeners;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.logging.Level;
import me.simpmc.simpmcpunish.SimpMCPunish;
import me.simpmc.simpmcpunish.model.Punishment;
import me.simpmc.simpmcpunish.util.RateLimitedLogger;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerKickEvent;
import org.bukkit.event.player.PlayerQuitEvent;

/**
 * Enforces bans during the pre-login phase.
 *
 * <p>When the database cannot be reached or the check times out the login is
 * denied by default: silently letting everybody in would disable the plugin's
 * only hard guarantee. Operators can opt into the old fail-open behaviour with
 * {@code behavior.deny-login-on-database-error: false}.</p>
 */
public final class PunishmentListener implements Listener {
    private final SimpMCPunish plugin;
    private final RateLimitedLogger rateLimitedLog;
    /**
     * Cached bypass decision, refreshed on join/quit.
     *
     * <p>Permissions cannot be resolved reliably during {@code AsyncPlayerPreLogin}
     * (no online {@link Player} exists yet), so the last known answer is reused.</p>
     */
    private final Cache<UUID, Boolean> bypassCache = Caffeine.newBuilder()
            .maximumSize(4096)
            .expireAfterWrite(30L, TimeUnit.MINUTES)
            .build();

    public PunishmentListener(SimpMCPunish plugin) {
        this.plugin = plugin;
        this.rateLimitedLog = new RateLimitedLogger(plugin.getLogger(), 30_000L);
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onAsyncPreLogin(AsyncPlayerPreLoginEvent event) {
        if (event.getLoginResult() != AsyncPlayerPreLoginEvent.Result.ALLOWED) {
            return;
        }
        UUID uuid = event.getUniqueId();
        String name = event.getName();
        String ipAddress = normalizeIp(event.getAddress());

        if (this.isBypassed(uuid)) {
            return;
        }

        if (!this.plugin.getDatabaseManager().isConnected()) {
            this.handleDatabaseFailure(event, name, "数据库未连接", null);
            return;
        }

        try {
            Optional<Punishment> activeBan = this.plugin.getPunishmentManager()
                    .findActiveBan(uuid, ipAddress)
                    .get(this.loginCheckTimeoutMillis(), TimeUnit.MILLISECONDS);
            if (activeBan.isPresent() && !activeBan.get().isExpired()) {
                Punishment punishment = activeBan.get();
                event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_BANNED,
                        this.plugin.getPunishmentManager().buildDisconnectMessage(name, punishment.staffName(),
                                punishment.type(), punishment.reason(), punishment.expiresAt()));
                return;
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            this.handleDatabaseFailure(event, name, "登录检查被中断", interrupted);
            return;
        } catch (ExecutionException | TimeoutException exception) {
            this.handleDatabaseFailure(event, name, "读取封禁状态失败", exception);
            return;
        }

        this.plugin.getPunishmentDAO().savePlayerIp(uuid, name, ipAddress);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPlayerKick(PlayerKickEvent event) {
        if (this.plugin.getPunishmentManager().consumeKickLeaveMessageSuppression(event.getPlayer().getUniqueId())) {
            // 1.8 only exposes the legacy String leave message. CraftBukkit 1.8
            // ignores it and always broadcasts the quit message, so this is best
            // effort (the suppression flag is still consumed for /simpunish status).
            event.setLeaveMessage(null);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        this.rememberBypass(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        this.rememberBypass(event.getPlayer());
    }

    private void rememberBypass(Player player) {
        String bypassPermission = this.plugin.getConfig().getString("bypass.permission", "simpmc-punish.bypass");
        this.bypassCache.put(player.getUniqueId(), player.isOp() || player.hasPermission(bypassPermission));
    }

    private boolean isBypassed(UUID uuid) {
        Boolean remembered = this.bypassCache.getIfPresent(uuid);
        if (remembered != null) {
            return remembered;
        }
        String bypassPermission = this.plugin.getConfig().getString("bypass.permission", "simpmc-punish.bypass");
        Player online = Bukkit.getPlayer(uuid);
        if (online != null) {
            boolean bypassed = online.isOp() || online.hasPermission(bypassPermission);
            this.bypassCache.put(uuid, bypassed);
            return bypassed;
        }
        // Never-seen UUID: offline players have no permission attachments, so only OP can bypass.
        return Bukkit.getOfflinePlayer(uuid).isOp();
    }

    private void handleDatabaseFailure(AsyncPlayerPreLoginEvent event, String playerName, String operation,
                                       Exception exception) {
        if (exception != null) {
            this.rateLimitedLog.warning("login-check",
                    "检查 " + playerName + " 的封禁状态时出现异常（" + operation + "）", exception);
        } else {
            this.rateLimitedLog.warning("login-check", "检查 " + playerName + " 的封禁状态失败：" + operation, null);
        }
        if (this.plugin.denyLoginOnDatabaseError()) {
            event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER,
                    this.plugin.getMessagesManager().message("errors.database-unavailable"));
        } else {
            this.plugin.getLogger().warning("已按配置放行 " + playerName + "：数据库检查失败但 fail-open 已启用。");
        }
    }

    private long loginCheckTimeoutMillis() {
        return Math.max(250L, this.plugin.getConfig().getLong("cache.login-check-timeout-ms", 5000L));
    }

    private static String normalizeIp(java.net.InetAddress address) {
        if (address == null) {
            return null;
        }
        String ipAddress = address.getHostAddress();
        return ipAddress.startsWith("::ffff:") ? ipAddress.substring(7) : ipAddress;
    }
}
