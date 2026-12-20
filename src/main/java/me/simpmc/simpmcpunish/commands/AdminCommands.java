package me.simpmc.simpmcpunish.commands;

import co.aikar.commands.annotation.CommandAlias;
import co.aikar.commands.annotation.CommandPermission;
import co.aikar.commands.annotation.Default;
import co.aikar.commands.annotation.Description;
import co.aikar.commands.annotation.Optional;
import co.aikar.commands.annotation.Subcommand;
import co.aikar.commands.annotation.Syntax;
import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Level;
import me.simpmc.simpmcpunish.SimpMCPunish;
import me.simpmc.simpmcpunish.cache.CacheManager;
import me.simpmc.simpmcpunish.database.DatabaseManager;
import me.simpmc.simpmcpunish.service.PunishmentService;
import me.simpmc.simpmcpunish.util.AuditLog;
import me.simpmc.simpmcpunish.util.MessageUtil;
import me.simpmc.simpmcpunish.util.Placeholder;
import org.bukkit.command.CommandSender;

/**
 * Administrative root command: {@code /simpunish reload|help|status|audit}.
 *
 * <p>The help page is data driven: {@code messages.yml} owns the header, footer
 * and the list of {@code permission}/{@code line} entries, and only the lines the
 * sender may actually use are shown.</p>
 */
@CommandAlias("simpunish")
public class AdminCommands extends CommandSupport {

    public AdminCommands(SimpMCPunish plugin) {
        super(plugin);
    }

    @Default
    @CommandPermission("simpmc-punish.help")
    public void onRoot(CommandSender sender) {
        this.sendHelp(sender);
    }

    @Subcommand("reload|重载")
    @CommandPermission("simpmc-punish.admin")
    @Description("重载插件配置")
    public void onReload(CommandSender sender) {
        // Config, messages, icons and escalation commands are all Bukkit API calls.
        this.scheduler().runSync(() -> {
            try {
                this.plugin.reloadPlugin(this.staffDisplayName(sender));
                this.send(sender, "admin.reload.success");
            } catch (RuntimeException exception) {
                this.plugin.getLogger().log(Level.SEVERE, "重载 SimpMC-Punish 失败", exception);
                this.send(sender, "admin.reload.failed");
            }
        });
    }

    @Subcommand("help|帮助")
    @CommandPermission("simpmc-punish.help")
    @Description("显示 SimpMC-Punish 命令帮助")
    public void onHelp(CommandSender sender) {
        this.sendHelp(sender);
    }

    @Subcommand("status|状态")
    @CommandPermission("simpmc-punish.admin")
    @Description("查看插件运行状态与生效设置")
    public void onStatus(CommandSender sender) {
        // Pure in-memory reads; the hop keeps config access and message delivery on
        // the sender's own thread (region thread for Folia players).
        this.runForSender(sender, () -> this.sendStatus(sender));
    }

    @Subcommand("audit|审计")
    @CommandPermission("simpmc-punish.admin")
    @Description("查看最近的审计日志")
    @Syntax("[数量]")
    public void onAudit(CommandSender sender, @Optional String countInput) {
        int requested = 20;
        if (countInput != null && !countInput.isBlank()) {
            try {
                requested = Integer.parseInt(countInput.trim());
            } catch (NumberFormatException notANumber) {
                this.send(sender, "audit.invalid-count");
                return;
            }
        }
        if (requested < 1 || requested > 100) {
            this.send(sender, "audit.invalid-count");
            return;
        }
        AuditLog auditLog = this.plugin.getAuditLog();
        if (auditLog == null) {
            this.send(sender, "audit.empty");
            return;
        }
        final int maxLines = requested;
        // File IO never runs on the sender's thread; only the rendering hops back.
        this.scheduler().runAsync(() -> {
            List<String> lines;
            try {
                lines = auditLog.tail(maxLines);
            } catch (IOException exception) {
                this.plugin.getLogger().log(Level.WARNING, "读取审计日志失败", exception);
                this.send(sender, "audit.error");
                return;
            }
            this.runForSender(sender, () -> this.sendAuditLines(sender, lines));
        });
    }

    private void sendHelp(CommandSender sender) {
        this.runForSender(sender, () -> {
            sender.sendMessage(this.msg().message("help.header"));
            List<Map<?, ?>> entries = this.msg().getConfig().getMapList("help.entries");
            for (Map<?, ?> entry : entries) {
                if (entry == null) {
                    continue;
                }
                Object line = entry.get("line");
                if (line == null || line.toString().isBlank()) {
                    continue;
                }
                Object permission = entry.get("permission");
                if (permission != null && !permission.toString().isBlank()
                        && !sender.hasPermission(permission.toString())) {
                    continue;
                }
                sender.sendMessage(MessageUtil.parseTemplate(line.toString()));
            }
            sender.sendMessage(this.msg().message("help.footer"));
        });
    }

    private void sendStatus(CommandSender sender) {
        var messages = this.msg();
        DatabaseManager database = this.plugin.getDatabaseManager();
        CacheManager cache = this.plugin.getCacheManager();
        var config = this.plugin.getConfig();

        sender.sendMessage(messages.message("status.header"));
        DatabaseManager.PoolStats pool = database.poolStats();
        sender.sendMessage(messages.message("status.database",
                Placeholder.of("{type}", database.getDatabaseType().toUpperCase(Locale.ROOT)),
                Placeholder.of("{state}", messages.raw(database.isConnected()
                        ? "status.state-connected" : "status.state-degraded", "unknown")),
                Placeholder.of("{active}", pool.activeConnections()),
                Placeholder.of("{idle}", pool.idleConnections()),
                Placeholder.of("{total}", pool.totalConnections()),
                Placeholder.of("{awaiting}", pool.threadsAwaitingConnection()),
                Placeholder.of("{timeout}", database.getConnectionTimeoutMillis())));
        sender.sendMessage(messages.message("status.executor",
                Placeholder.of("{queued}", database.executorQueueDepth())));

        sender.sendMessage(messages.message("status.cache-header"));
        for (CacheManager.CacheStat stat : cache.stats()) {
            sender.sendMessage(messages.message("status.cache-line",
                    Placeholder.of("{name}", messages.raw("status.cache-name." + stat.name(), stat.name())),
                    Placeholder.of("{size}", stat.size()),
                    Placeholder.of("{hitrate}", String.format(Locale.ROOT, "%.1f%%", stat.hitRate() * 100.0)),
                    Placeholder.of("{evictions}", stat.evictions())));
        }

        PunishmentService service = this.plugin.getPunishmentService();
        sender.sendMessage(messages.message("status.service",
                Placeholder.of("{locked}", service == null ? 0 : service.pendingLocks()),
                Placeholder.of("{sessions}", this.plugin.getInputSessionManager() == null
                        ? 0 : this.plugin.getInputSessionManager().size()),
                Placeholder.of("{suppressed}", this.plugin.getPunishmentNotifier() == null
                        ? 0 : this.plugin.getPunishmentNotifier().leaveMessageSuppressionSize())));

        sender.sendMessage(messages.message("status.settings-header"));
        sender.sendMessage(messages.message("status.settings-behavior",
                Placeholder.of("{deny-login}", this.enabledText(this.plugin.denyLoginOnDatabaseError())),
                Placeholder.of("{block-chat}", this.enabledText(
                        config.getBoolean("behavior.block-chat-on-database-error", true)))));
        sender.sendMessage(messages.message("status.settings-cache",
                Placeholder.of("{ban-expiry}", cache.banExpiryMinutes()),
                Placeholder.of("{negative}", cache.banNegativeExpirySeconds()),
                Placeholder.of("{mute}", cache.muteExpirySeconds()),
                Placeholder.of("{mute-negative}", cache.muteNegativeExpirySeconds()),
                Placeholder.of("{max-size}", cache.maxSize())));
        sender.sendMessage(messages.message("status.settings-timeouts",
                Placeholder.of("{login-timeout}", Math.max(250L,
                        config.getLong("cache.login-check-timeout-ms", 5000L))),
                Placeholder.of("{mute-timeout}", Math.max(100L,
                        config.getLong("cache.mute-check-timeout-ms", 1000L)))));
        int retentionDays = Math.max(0, config.getInt("history.retention-days", 0));
        String retention = retentionDays > 0
                ? messages.raw("status.retention-days", "{days} 天")
                        .replace("{days}", String.valueOf(retentionDays))
                : messages.raw("status.retention-never", "0（永不删除）");
        sender.sendMessage(messages.message("status.settings-misc",
                Placeholder.of("{retention}", retention),
                Placeholder.of("{notification}",
                        config.getString("notifications.permission", "simpmc-punish.staff")),
                Placeholder.of("{bypass}", config.getString("bypass.permission", "simpmc-punish.bypass")),
                Placeholder.of("{escalations}", this.plugin.getEscalationCommandManager() == null
                        ? 0 : this.plugin.getEscalationCommandManager().count())));
        sender.sendMessage(messages.message("status.footer"));
    }

    private void sendAuditLines(CommandSender sender, List<String> lines) {
        var messages = this.msg();
        sender.sendMessage(messages.message("audit.header", Placeholder.of("{count}", lines.size())));
        if (lines.isEmpty()) {
            sender.sendMessage(messages.message("audit.empty"));
        } else {
            for (String line : lines) {
                sender.sendMessage(messages.message("audit.entry", Placeholder.of("{line}", line)));
            }
        }
        sender.sendMessage(messages.message("audit.footer", Placeholder.of("{count}", lines.size())));
    }

    private String enabledText(boolean enabled) {
        return this.msg().raw(enabled ? "status.enabled" : "status.disabled", enabled ? "true" : "false");
    }
}
