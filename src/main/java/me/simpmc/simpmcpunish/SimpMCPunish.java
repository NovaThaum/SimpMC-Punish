package me.simpmc.simpmcpunish;

import co.aikar.commands.PaperCommandManager;
import fr.mrmicky.fastinv.FastInvManager;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import me.simpmc.simpmcpunish.cache.CacheManager;
import me.simpmc.simpmcpunish.commands.AdminCommands;
import me.simpmc.simpmcpunish.commands.EscalationCommandManager;
import me.simpmc.simpmcpunish.commands.InfoCommands;
import me.simpmc.simpmcpunish.commands.IpPunishmentCommands;
import me.simpmc.simpmcpunish.commands.PlayerPunishmentCommands;
import me.simpmc.simpmcpunish.database.DatabaseManager;
import me.simpmc.simpmcpunish.database.PunishmentDAO;
import me.simpmc.simpmcpunish.gui.DurationGUI;
import me.simpmc.simpmcpunish.gui.HistoryGUI;
import me.simpmc.simpmcpunish.gui.PunishmentGUI;
import me.simpmc.simpmcpunish.listeners.PlayerChatListener;
import me.simpmc.simpmcpunish.listeners.PunishmentListener;
import me.simpmc.simpmcpunish.manager.PunishmentManager;
import me.simpmc.simpmcpunish.notify.BukkitPunishmentNotifier;
import me.simpmc.simpmcpunish.scheduler.SchedulerManager;
import me.simpmc.simpmcpunish.service.MaintenanceService;
import me.simpmc.simpmcpunish.service.MaintenanceSettings;
import me.simpmc.simpmcpunish.service.PlayerLockRegistry;
import me.simpmc.simpmcpunish.service.PunishmentNotifier;
import me.simpmc.simpmcpunish.service.PunishmentService;
import me.simpmc.simpmcpunish.session.InputSessionManager;
import me.simpmc.simpmcpunish.util.AuditLog;
import me.simpmc.simpmcpunish.util.ConfigValidator;
import me.simpmc.simpmcpunish.util.DurationText;
import me.simpmc.simpmcpunish.util.MessageUtil;
import me.simpmc.simpmcpunish.util.MessagesManager;
import me.simpmc.simpmcpunish.util.Placeholder;
import net.kyori.adventure.text.Component;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.Listener;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Plugin entry point. Owns the lifecycle of every subsystem and keeps shutdown
 * ordering explicit: tasks are cancelled, then the database executor drains,
 * and only then is the connection pool closed.
 */
public final class SimpMCPunish extends JavaPlugin {
    private static volatile SimpMCPunish instance;
    private static final int MAX_KEY_VALIDATION_WARNINGS = 20;

    private SchedulerManager schedulerManager;
    private DatabaseManager databaseManager;
    private CacheManager cacheManager;
    private PunishmentManager punishmentManager;
    private PunishmentService punishmentService;
    private PunishmentNotifier punishmentNotifier;
    private MaintenanceService maintenanceService;
    private PunishmentDAO punishmentDAO;
    private MessagesManager messagesManager;
    private DurationText durationText;
    private InputSessionManager inputSessionManager;
    private PaperCommandManager commandManager;
    private EscalationCommandManager escalationCommandManager;
    private PlayerChatListener chatListener;
    private AuditLog auditLog;
    private volatile boolean disabling;

    @Override
    public void onEnable() {
        instance = this;
        long startTime = System.currentTimeMillis();
        this.saveDefaultConfig();

        this.messagesManager = new MessagesManager(this);
        this.auditLog = new AuditLog(new File(this.getDataFolder(), "audit.log").toPath(), this.getLogger());
        this.printBanner();
        this.validateConfigurationKeys();

        this.schedulerManager = new SchedulerManager(this);
        this.getLogger().info("调度器已初始化" + (this.schedulerManager.isFolia() ? "（Folia 模式）" : "（Bukkit 模式）"));

        this.databaseManager = new DatabaseManager(this);
        if (!this.databaseManager.initialize()) {
            this.getLogger().severe("数据库初始化失败，SimpMC-Punish 将停止启用以避免使用不可靠的数据。请检查数据库配置。");
            this.getServer().getPluginManager().disablePlugin(this);
            return;
        }
        this.punishmentDAO = new PunishmentDAO(this, this.databaseManager);
        this.cacheManager = new CacheManager(this);
        this.durationText = new DurationText(this.messagesManager);
        BukkitPunishmentNotifier bukkitNotifier =
                new BukkitPunishmentNotifier(this, this.messagesManager, this.durationText);
        this.punishmentNotifier = bukkitNotifier;
        this.punishmentService = new PunishmentService(this.punishmentDAO, this.cacheManager,
                new PlayerLockRegistry(), this.punishmentNotifier, this.messagesManager, this.auditLog);
        this.punishmentManager = new PunishmentManager(this.punishmentService, bukkitNotifier, this.durationText);
        MaintenanceSettings maintenanceSettings = this.loadMaintenanceSettings();
        this.maintenanceService = new MaintenanceService(this.punishmentDAO, maintenanceSettings, this.getLogger());
        long maintenanceInterval = maintenanceSettings.expiryCheckIntervalSeconds();
        this.schedulerManager.runAsyncRepeating(this.maintenanceService::runOnce, maintenanceInterval,
                maintenanceInterval, java.util.concurrent.TimeUnit.SECONDS);
        this.inputSessionManager = new InputSessionManager(this);

        try {
            FastInvManager.register(this);
            PunishmentGUI.initializeIcons();
            DurationGUI.initializeIcons();
            HistoryGUI.initializeIcons();
            this.getLogger().info("菜单图标已预缓存");
        } catch (RuntimeException exception) {
            this.getLogger().log(java.util.logging.Level.WARNING, "初始化菜单图标失败，GUI 将使用回退图标", exception);
        }

        this.registerCommands();
        this.escalationCommandManager = new EscalationCommandManager(this);
        this.escalationCommandManager.reload();
        this.registerListeners();
        this.logStartupSummary();

        long loadTime = System.currentTimeMillis() - startTime;
        this.getLogger().info("SimpMC-Punish v" + this.getPluginMeta().getVersion() + " 已启用！（" + loadTime + "ms）");
    }

    @Override
    public void onDisable() {
        this.disabling = true;
        this.getLogger().info("正在关闭 SimpMC-Punish...");
        if (this.escalationCommandManager != null) {
            this.escalationCommandManager.unregisterAll();
        }
        if (this.schedulerManager != null) {
            this.schedulerManager.shutdown();
        }
        if (this.inputSessionManager != null) {
            this.inputSessionManager.cancelAll();
        }
        if (this.auditLog != null) {
            this.auditLog.shutdown();
        }
        if (this.databaseManager != null) {
            this.databaseManager.shutdown();
        }
        if (this.cacheManager != null) {
            this.cacheManager.clear();
        }
        instance = null;
        this.getLogger().info("SimpMC-Punish 已关闭。");
    }

    /** Reloads every configuration value that can be applied without a restart. */
    public void reloadPlugin() {
        this.reloadPlugin(null);
    }

    /**
     * Reloads the plugin configuration and records the reload in the audit log.
     *
     * @param actor display name of the staff member that triggered the reload,
     *              or {@code null} for an internal reload
     */
    public void reloadPlugin(String actor) {
        this.reloadConfig();
        if (this.messagesManager != null) {
            this.messagesManager.reload();
        }
        if (this.cacheManager != null) {
            this.cacheManager.clear();
            this.cacheManager.applyConfig(this);
        }
        if (this.chatListener != null) {
            this.chatListener.reloadSettings();
        }
        if (this.inputSessionManager != null) {
            this.inputSessionManager.cancelAll();
        }
        try {
            PunishmentGUI.initializeIcons();
            DurationGUI.initializeIcons();
            HistoryGUI.initializeIcons();
        } catch (RuntimeException exception) {
            this.getLogger().log(java.util.logging.Level.WARNING, "重载菜单图标失败", exception);
        }
        if (this.escalationCommandManager != null) {
            this.escalationCommandManager.reload();
        }
        this.getLogger().info("配置、消息与自定义处罚命令已重载。"
                + "（数据库连接池大小与缓存容量需要完整重启才能生效）");
        if (this.auditLog != null) {
            this.auditLog.record(actor == null || actor.isBlank() ? "system" : actor, "config.reload", "-",
                    "config.yml, messages.yml, escalation.commands");
        }
    }

    /** Whether a failed database check must deny logins (fail-closed by default). */
    public boolean denyLoginOnDatabaseError() {
        return this.getConfig().getBoolean("behavior.deny-login-on-database-error", true);
    }

    public boolean isDisabling() {
        return this.disabling;
    }

    /**
     * Reads the maintenance settings from {@code config.yml}, clamping invalid
     * values to the historical defaults instead of failing plugin start-up.
     */
    private MaintenanceSettings loadMaintenanceSettings() {
        int retentionDays = Math.max(0, this.getConfig().getInt("history.retention-days", 0));
        int interval = Math.max(10, this.getConfig().getInt("cache.expiry-check-interval", 60));
        return new MaintenanceSettings(retentionDays, interval, MaintenanceSettings.DEFAULT_PRUNE_BATCH);
    }

    // ------------------------------------------------------------------
    // Startup diagnostics
    // ------------------------------------------------------------------

    /**
     * Logs one compact INFO summary of the effective settings and one WARN when
     * a risky combination is configured.
     */
    private void logStartupSummary() {
        var config = this.getConfig();
        String version = this.getPluginMeta().getVersion();
        boolean mysql = this.databaseManager.isMysql();
        boolean denyLogin = this.denyLoginOnDatabaseError();
        boolean blockChat = config.getBoolean("behavior.block-chat-on-database-error", true);
        int poolSize = this.databaseManager.getPoolSize();
        int retentionDays = Math.max(0, config.getInt("history.retention-days", 0));
        long loginTimeout = Math.max(250L, config.getLong("cache.login-check-timeout-ms", 5000L));
        long muteTimeout = Math.max(100L, config.getLong("cache.mute-check-timeout-ms", 1000L));
        int escalationCount = this.escalationCommandManager == null
                ? 0 : this.escalationCommandManager.count();
        String permissionNotifications = config.getString("notifications.permission", "simpmc-punish.staff");
        String permissionBypass = config.getString("bypass.permission", "simpmc-punish.bypass");

        this.getLogger().info("===== SimpMC-Punish v" + version + " 生效设置 =====");
        this.getLogger().info("数据库: " + (mysql ? "MySQL" : "SQLite")
                + " | 状态: " + (this.databaseManager.isConnected() ? "connected" : "degraded")
                + " | 连接池: " + poolSize
                + " | 获取连接超时: " + this.databaseManager.getConnectionTimeoutMillis() + "ms");
        this.getLogger().info("故障策略: 拒绝登录=" + denyLogin + " | 拦截聊天=" + blockChat);
        this.getLogger().info("缓存: 处罚 " + this.cacheManager.banExpiryMinutes() + " 分钟"
                + " | 未处罚 " + this.cacheManager.banNegativeExpirySeconds() + " 秒"
                + " | 禁言 " + this.cacheManager.muteExpirySeconds() + " 秒"
                + " | 未禁言 " + this.cacheManager.muteNegativeExpirySeconds() + " 秒"
                + " | 容量 " + this.cacheManager.maxSize());
        this.getLogger().info("检查超时: 登录 " + loginTimeout + "ms | 聊天 " + muteTimeout + "ms");
        this.getLogger().info("历史保留: " + (retentionDays > 0 ? retentionDays + " 天" : "永不删除")
                + " | 自定义处罚命令: " + escalationCount + " 个");
        this.getLogger().info("权限: 通知 " + permissionNotifications + " | 绕过 " + permissionBypass);

        List<String> risks = new ArrayList<>(2);
        if (!mysql && poolSize > 10) {
            risks.add("SQLite 连接池大小为 " + poolSize + "（建议不超过 10，否则并发写入更容易出现锁等待）");
        }
        if (!denyLogin && !blockChat) {
            risks.add("deny-login 与 block-chat 均已关闭，数据库故障时玩家可以绕过封禁/禁言检查");
        }
        if (!risks.isEmpty()) {
            this.getLogger().warning("检测到风险配置: " + String.join("；", risks) + "。");
        }
    }

    /**
     * Compares the user's {@code config.yml} and {@code messages.yml} keys with
     * the bundled resources and reports unknown keys with a typo suggestion.
     */
    private void validateConfigurationKeys() {
        this.validateKeys("config.yml", "配置");
        this.validateKeys("messages.yml", "消息");
    }

    private void validateKeys(String fileName, String label) {
        File userFile = new File(this.getDataFolder(), fileName);
        if (!userFile.isFile()) {
            return;
        }
        try {
            YamlConfiguration userConfig = YamlConfiguration.loadConfiguration(userFile);
            YamlConfiguration bundledConfig;
            try (InputStream stream = this.getResource(fileName)) {
                if (stream == null) {
                    return;
                }
                try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
                    bundledConfig = YamlConfiguration.loadConfiguration(reader);
                }
            }
            Set<String> userKeys = ConfigValidator.leafKeys(userConfig);
            Set<String> bundledKeys = ConfigValidator.leafKeys(bundledConfig);
            ConfigValidator.Diff diff = ConfigValidator.diff(userKeys, bundledKeys);

            List<String> unknown = diff.unknownKeys();
            int shown = 0;
            for (String key : unknown) {
                if (shown >= MAX_KEY_VALIDATION_WARNINGS) {
                    break;
                }
                String suggestion = ConfigValidator.suggest(key, bundledKeys)
                        .map(candidate -> "，是否应改为 '" + candidate + "'？")
                        .orElse("（该键不会被使用）");
                this.getLogger().warning(label + "文件 " + fileName + " 中存在未知配置键: " + key + suggestion);
                shown++;
            }
            if (shown < unknown.size()) {
                this.getLogger().warning(label + "文件 " + fileName + " 还有 "
                        + (unknown.size() - shown) + " 个未知配置键未列出。");
            }
            this.getLogger().info(fileName + " 配置键校验完成：缺少内置默认键 "
                    + diff.missingKeys().size() + " 个（自动使用内置默认值），未知键 " + unknown.size() + " 个。");
        } catch (IOException | RuntimeException exception) {
            this.getLogger().log(java.util.logging.Level.WARNING,
                    "校验 " + fileName + " 的配置键失败", exception);
        }
    }

    private void printBanner() {
        String version = this.getPluginMeta().getVersion();
        List<Component> lines = this.messagesManager.messageList("console.banner", Placeholder.of("{version}", version));
        if (lines.isEmpty()) {
            lines = List.of(
                    MessageUtil.parseTemplate("&8========================================"),
                    MessageUtil.parseTemplate("&cSimpMC-Punish &7v" + version),
                    MessageUtil.parseTemplate("&7专业 Minecraft 处罚管理系统"),
                    MessageUtil.parseTemplate("&7作者: &eGPT5.5, Minecraft0122, SimpMC"),
                    MessageUtil.parseTemplate("&8========================================"));
        }
        for (Component line : lines) {
            this.getServer().getConsoleSender().sendMessage(MessageUtil.toLegacyString(line));
        }
    }

    private void registerCommands() {
        this.commandManager = new PaperCommandManager(this);
        try {
            this.commandManager.enableUnstableAPI("help");
        } catch (RuntimeException exception) {
            this.getLogger().log(java.util.logging.Level.FINE, "ACF help API 不可用", exception);
        }
        // ACF ships a complete Simplified Chinese bundle; load it explicitly so the
        // permission/syntax errors are readable for a Chinese server, and route the
        // permission denial text through messages.yml.
        co.aikar.commands.Locales locales = this.commandManager.getLocales();
        java.util.Locale previousLocale = locales.getDefaultLocale();
        try {
            this.commandManager.addSupportedLanguage(co.aikar.commands.Locales.SIMPLIFIED_CHINESE);
            locales.loadMissingBundles();
            locales.setDefaultLocale(co.aikar.commands.Locales.SIMPLIFIED_CHINESE);
            co.aikar.commands.CommandIssuer consoleIssuer =
                    this.commandManager.getCommandIssuer(this.getServer().getConsoleSender());
            if (locales.getOptionalMessage(consoleIssuer,
                    co.aikar.commands.MessageKeys.INVALID_SYNTAX.getMessageKey()) == null) {
                // The Chinese bundle is unavailable on this classpath; keep the default.
                this.getLogger().warning("ACF 中文语言包不可用，命令提示将继续使用默认语言。");
                if (previousLocale != null) {
                    locales.setDefaultLocale(previousLocale);
                }
            }
        } catch (RuntimeException exception) {
            this.getLogger().log(java.util.logging.Level.FINE, "ACF 中文语言包加载失败，继续使用默认语言", exception);
            if (previousLocale != null) {
                locales.setDefaultLocale(previousLocale);
            }
        }
        String permissionDenied = this.messagesManager.raw("errors.no-permission", "&c你没有权限执行该命令。");
        locales.addMessage(locales.getDefaultLocale(), co.aikar.commands.MessageKeys.PERMISSION_DENIED,
                permissionDenied);
        if (previousLocale != null && !previousLocale.equals(locales.getDefaultLocale())) {
            locales.addMessage(previousLocale, co.aikar.commands.MessageKeys.PERMISSION_DENIED, permissionDenied);
        }
        this.commandManager.getCommandCompletions().registerAsyncCompletion("players",
                context -> this.getServer().getOnlinePlayers().stream().map(player -> player.getName()).toList());
        this.commandManager.getCommandCompletions().registerAsyncCompletion("banlistFilters",
                context -> List.of(
                        "type:BAN",
                        "type:TEMPBAN",
                        "type:BANIP",
                        "type:TEMPBANIP",
                        "order:newest",
                        "order:oldest"));
        this.commandManager.registerCommand(new PlayerPunishmentCommands(this));
        this.commandManager.registerCommand(new IpPunishmentCommands(this));
        this.commandManager.registerCommand(new InfoCommands(this));
        this.commandManager.registerCommand(new AdminCommands(this));
    }

    public void reloadEscalationCommands() {
        if (this.escalationCommandManager != null) {
            this.escalationCommandManager.reload();
        }
    }

    private void registerListeners() {
        this.getServer().getPluginManager().registerEvents(new PunishmentListener(this), this);
        this.chatListener = new PlayerChatListener(this);
        this.getServer().getPluginManager().registerEvents((Listener) this.chatListener, this);
    }

    public static SimpMCPunish getInstance() {
        return instance;
    }

    public SchedulerManager getSchedulerManager() {
        return this.schedulerManager;
    }

    public DatabaseManager getDatabaseManager() {
        return this.databaseManager;
    }

    public CacheManager getCacheManager() {
        return this.cacheManager;
    }

    public PunishmentManager getPunishmentManager() {
        return this.punishmentManager;
    }

    public PunishmentService getPunishmentService() {
        return this.punishmentService;
    }

    public PunishmentNotifier getPunishmentNotifier() {
        return this.punishmentNotifier;
    }

    public PunishmentDAO getPunishmentDAO() {
        return this.punishmentDAO;
    }

    public PaperCommandManager getCommandManager() {
        return this.commandManager;
    }

    public MessagesManager getMessagesManager() {
        return this.messagesManager;
    }

    public InputSessionManager getInputSessionManager() {
        return this.inputSessionManager;
    }

    public PlayerChatListener getChatListener() {
        return this.chatListener;
    }

    public EscalationCommandManager getEscalationCommandManager() {
        return this.escalationCommandManager;
    }

    public AuditLog getAuditLog() {
        return this.auditLog;
    }
}
