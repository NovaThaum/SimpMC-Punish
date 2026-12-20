package me.simpmc.simpmcpunish.velocity;

import com.velocitypowered.api.command.CommandManager;
import com.velocitypowered.api.command.CommandMeta;
import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.event.EventTask;
import com.velocitypowered.api.event.ResultedEvent;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.LoginEvent;
import com.velocitypowered.api.event.player.KickedFromServerEvent;
import com.velocitypowered.api.event.player.ServerPreConnectEvent;
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent;
import com.velocitypowered.api.event.proxy.ProxyShutdownEvent;
import com.velocitypowered.api.plugin.Plugin;
import com.velocitypowered.api.plugin.annotation.DataDirectory;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.scheduler.ScheduledTask;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import net.kyori.adventure.text.Component;
import org.slf4j.Logger;

@Plugin(
        id = "simpmc-punish-velocity",
        name = "SimpMC-Punish Velocity",
        version = "3.4.0",
        description = "SimpMC-Punish 的 Velocity 全网处罚执行与管理面板",
        authors = {"GPT5.5", "Minecraft0122", "SimpMC"})
public final class SimpMCPunishVelocity {
    private static final int MAX_LOGIN_LOG_ENTRIES = 4096;
    private static final String COMMAND_NAME = "simpmc-punish-velocity";
    private static final String RELOAD_PERMISSION = "simpmc-punish-velocity.reload";

    private final ProxyServer proxy;
    private final Logger logger;
    private final Path dataDirectory;
    private final ExecutorService databaseExecutor = Executors.newFixedThreadPool(4, runnable -> {
        Thread thread = new Thread(runnable, "SimpMC-Punish-Velocity-Database");
        thread.setDaemon(true);
        return thread;
    });
    private final VelocityMetrics metrics = new VelocityMetrics();
    private final AtomicReference<BanSnapshot> snapshot = new AtomicReference<>(BanSnapshot.empty());
    private final AtomicBoolean refreshRunning = new AtomicBoolean();
    private final AtomicBoolean closing = new AtomicBoolean();
    private final AtomicBoolean startupWarned = new AtomicBoolean();
    private final AtomicLong lastDatabaseErrorLogAt = new AtomicLong();
    /** 串行化配置热重载，避免两条命令同时重启面板。 */
    private final Object reloadLock = new Object();
    /**
     * 拒绝登录日志的节流表。只在同步任务中按窗口清理，并由 {@link #MAX_LOGIN_LOG_ENTRIES} 兜底，
     * 因此不会像旧实现一样无界增长。
     */
    private final Map<String, Long> loginLogTimes = new ConcurrentHashMap<>();
    private volatile VelocityConfiguration configuration;
    private volatile VelocityDatabase database;
    private volatile VelocityMessageRenderer renderer;
    private volatile VelocityConsoleAudit consoleAudit;
    private volatile EmbeddedWebServer webServer;
    private volatile ScheduledTask syncTask;
    private volatile VelocityDatabase.ChangeToken lastBanToken;

    public SimpMCPunishVelocity(ProxyServer proxy, Logger logger, @DataDirectory Path dataDirectory) {
        this.proxy = proxy;
        this.logger = logger;
        this.dataDirectory = dataDirectory;
    }

    @Subscribe
    public void onProxyInitialize(ProxyInitializeEvent ignored) {
        if (this.closing.get()) {
            return;
        }
        registerReloadCommand();
        submit(() -> {
            if (!this.closing.get()) {
                initialize();
            }
        });
    }

    @Subscribe
    public void onProxyShutdown(ProxyShutdownEvent ignored) {
        close();
    }

    /** 注册 {@code /simpmc-punish-velocity reload}；注册失败只影响热重载，不影响处罚功能。 */
    private void registerReloadCommand() {
        try {
            CommandManager commandManager = this.proxy.getCommandManager();
            CommandMeta meta = commandManager.metaBuilder(COMMAND_NAME).plugin(this).build();
            commandManager.register(meta, new ReloadCommand());
        } catch (RuntimeException error) {
            this.logger.warn("注册 /{} 命令失败，配置热重载不可用: {}", COMMAND_NAME, error.getMessage());
        }
    }

    @Subscribe(priority = Short.MIN_VALUE)
    public EventTask onLogin(LoginEvent event) {
        if (!event.getResult().isAllowed()) {
            return null;
        }
        CompletableFuture<Void> check = submit(() -> {
            if (this.closing.get()) {
                return;
            }
            this.metrics.loginChecked();
            VelocityDatabase currentDatabase = this.database;
            VelocityConfiguration currentConfiguration = this.configuration;
            VelocityMessageRenderer currentRenderer = this.renderer;
            if (currentDatabase == null || currentConfiguration == null || currentRenderer == null) {
                handleStartupLogin(event, currentConfiguration, currentRenderer);
                return;
            }
            String ip = remoteIp(event.getPlayer().getRemoteAddress());
            UUID uuid = event.getPlayer().getUniqueId();
            try {
                Optional<PunishmentRecord> punishment =
                        currentDatabase.findActiveBan(uuid, ip, event.getPlayer().getUsername());
                if (punishment.isPresent()) {
                    event.setResult(ResultedEvent.ComponentResult.denied(currentRenderer.banScreen(punishment.get())));
                    this.metrics.loginDenied();
                    logDenied(event.getPlayer().getUsername(), ip, punishment.get());
                }
            } catch (Exception error) {
                logDatabaseFailure("读取登录处罚状态", error);
                if (currentConfiguration.denyLoginOnDatabaseError()) {
                    event.setResult(ResultedEvent.ComponentResult.denied(currentRenderer.databaseError()));
                    this.metrics.loginDenied();
                }
            }
        });
        return EventTask.resumeWhenComplete(check);
    }

    private void handleStartupLogin(LoginEvent event, VelocityConfiguration currentConfiguration,
                                    VelocityMessageRenderer currentRenderer) {
        if (currentConfiguration != null && currentConfiguration.denyLoginOnDatabaseError()) {
            event.setResult(ResultedEvent.ComponentResult.denied(currentRenderer == null
                    ? Component.text("处罚数据库暂时不可用，请稍后重试。")
                    : currentRenderer.databaseError()));
            this.metrics.loginDenied();
            return;
        }
        if (this.startupWarned.compareAndSet(false, true)) {
            this.logger.warn("登录检查发生在处罚数据库就绪前，已按 fail-open 放行；"
                    + "如需在数据库故障时拒绝登录，请设置 behavior.deny-login-on-database-error: true");
        }
    }

    @Subscribe(priority = Short.MIN_VALUE)
    public EventTask onServerPreConnect(ServerPreConnectEvent event) {
        if (!event.getResult().isAllowed()) {
            return null;
        }
        CompletableFuture<Void> check = submit(() -> {
            if (this.closing.get()) {
                return;
            }
            VelocityDatabase currentDatabase = this.database;
            VelocityConfiguration currentConfiguration = this.configuration;
            VelocityMessageRenderer currentRenderer = this.renderer;
            if (currentDatabase == null || currentConfiguration == null || currentRenderer == null) {
                if (currentConfiguration != null && currentConfiguration.denyLoginOnDatabaseError()) {
                    event.getPlayer().disconnect(currentRenderer == null
                            ? Component.text("处罚数据库暂时不可用，请稍后重试。")
                            : currentRenderer.databaseError());
                }
                return;
            }
            Player player = event.getPlayer();
            String ip = remoteIp(player.getRemoteAddress());
            try {
                Optional<PunishmentRecord> punishment =
                        currentDatabase.findActiveBan(player.getUniqueId(), ip, player.getUsername());
                if (punishment.isPresent()) {
                    logPunishmentAction("阻止切服", player.getUsername(), punishment.get(), null);
                    // 先拒绝连接，再下发封禁画面：只调用 disconnect 会让事件继续以 allowed 恢复，
                    // 玩家可能短暂连上后端并与异步断开形成竞态。
                    event.setResult(ServerPreConnectEvent.ServerResult.denied());
                    player.disconnect(currentRenderer.banScreen(punishment.get()));
                }
            } catch (Exception error) {
                logDatabaseFailure("读取切服处罚状态", error);
                if (currentConfiguration.denyLoginOnDatabaseError()) {
                    event.setResult(ServerPreConnectEvent.ServerResult.denied());
                    player.disconnect(currentRenderer.databaseError());
                }
            }
        });
        return EventTask.resumeWhenComplete(check);
    }

    @Subscribe(priority = Short.MIN_VALUE)
    public EventTask onKickedFromServer(KickedFromServerEvent event) {
        if (event.kickedDuringServerConnect()) {
            // 连接建立阶段的踢出已由 onServerPreConnect 处理，避免重复审计和重复断开。
            return null;
        }
        CompletableFuture<Void> check = submit(() -> {
            if (this.closing.get()) {
                return;
            }
            VelocityConfiguration currentConfiguration = this.configuration;
            VelocityMessageRenderer currentRenderer = this.renderer;
            VelocityDatabase currentDatabase = this.database;
            if (currentConfiguration == null || currentRenderer == null) {
                return;
            }
            Player player = event.getPlayer();
            String ip = remoteIp(player.getRemoteAddress());
            Optional<PunishmentRecord> punishment = Optional.empty();
            if (currentDatabase != null) {
                try {
                    punishment = currentDatabase.findActiveBan(player.getUniqueId(), ip, player.getUsername());
                } catch (Exception error) {
                    logDatabaseFailure("读取后端 kick 处罚状态", error);
                    punishment = this.snapshot.get().find(player.getUniqueId(), ip);
                }
            }
            if (punishment.isPresent()) {
                logPunishmentAction("全网断开", player.getUsername(), punishment.get(), null);
                event.setResult(KickedFromServerEvent.DisconnectPlayer.create(currentRenderer.banScreen(punishment.get())));
                return;
            }
            if (currentConfiguration.disconnectBackendKicks()) {
                Component reason = event.getServerKickReason().orElseGet(currentRenderer::fallbackKick);
                if (currentConfiguration.logBackendKicks()) {
                    VelocityConsoleAudit currentAudit = this.consoleAudit;
                    if (currentAudit != null) {
                        this.logger.info(currentAudit.backendKick(player.getUsername(),
                                event.getServer().getServerInfo().getName(), currentRenderer.auditReason(reason)));
                    }
                }
                event.setResult(KickedFromServerEvent.DisconnectPlayer.create(reason));
            }
        });
        return EventTask.resumeWhenComplete(check);
    }

    private void initialize() {
        VelocityDatabase loadedDatabase = null;
        try {
            VelocityConfiguration loaded = VelocityConfiguration.load(this.dataDirectory, this.logger);
            VelocityMessages messages = VelocityMessages.load(this.dataDirectory);
            this.configuration = loaded;
            this.renderer = new VelocityMessageRenderer(messages, loaded.maxReasonLength());
            this.consoleAudit = new VelocityConsoleAudit(loaded.maxReasonLength(), loaded.coloredAuditLogs());
            loadedDatabase = new VelocityDatabase(loaded, this.logger);
            this.database = loadedDatabase;
            if (this.closing.get()) {
                // close() 可能在赋值前已经执行完，此时需要由本线程回收刚创建的连接池。
                loadedDatabase.close();
                this.database = null;
                return;
            }
            try {
                loadedDatabase.validateSchema();
                loadedDatabase.markHealthy();
            } catch (Exception error) {
                loadedDatabase.markDegraded("处罚表结构校验失败，管理面板与处罚查询可能不可用", error);
            }
            queueRefresh();
            ScheduledTask scheduled = this.proxy.getScheduler().buildTask(this, () -> {
                pruneLoginLogTimes();
                queueRefresh();
            }).repeat(Duration.ofMillis(loaded.syncIntervalMs())).schedule();
            this.syncTask = scheduled;
            if (this.closing.get()) {
                scheduled.cancel();
                loadedDatabase.close();
                this.database = null;
                return;
            }
            startWebServer(loaded, loadedDatabase);
            if (this.closing.get()) {
                return;
            }
            if (loadedDatabase.degraded()) {
                this.logger.error("SimpMC-Punish Velocity 已启动，但处罚数据库处于降级状态：{}；"
                                + "处罚执行保持 fail-open，可通过管理面板 /api/health 查看。",
                        loadedDatabase.degradationReason());
            } else {
                this.logger.info("SimpMC-Punish Velocity 已启动，共享 MySQL 处罚同步已启用");
            }
            this.logger.info("控制台支持 Essentials 风格处罚审计日志；玩家断开消息仍使用 Minecraft 原版可翻译组件。");
        } catch (Exception error) {
            if (loadedDatabase != null && this.database != loadedDatabase) {
                loadedDatabase.close();
            }
            this.logger.error("SimpMC-Punish Velocity 初始化失败，插件保持 fail-open: {}", error.getMessage(), error);
        }
    }

    private void startWebServer(VelocityConfiguration loaded, VelocityDatabase loadedDatabase) {
        if (!loaded.webEnabled() || this.closing.get()) {
            return;
        }
        EmbeddedWebServer candidate = new EmbeddedWebServer(loaded,
                new VelocityPunishmentRepository(loadedDatabase), this.logger, this.metrics);
        try {
            candidate.start();
        } catch (Exception error) {
            candidate.close();
            if (error instanceof IllegalStateException) {
                this.logger.error("管理面板已拒绝启动: {}", error.getMessage());
            } else {
                this.logger.error("无法绑定 {}:{}，管理面板未启动（处罚执行不受影响）: {}",
                        loaded.webHost(), loaded.webPort(), error.getMessage());
            }
            return;
        }
        this.webServer = candidate;
        if (this.closing.get()) {
            candidate.close();
            this.webServer = null;
            return;
        }
        this.logger.info("SimpMC-Punish 管理面板已启动: http://{}:{}", loaded.webHost(), candidate.port());
    }

    /**
     * 热重载配置。
     *
     * <p>实现要点：</p>
     * <ul>
     *   <li>先构造新的配置/消息/渲染器/审计对象，全部成功后再发布，失败时保留旧配置；</li>
     *   <li>只替换 volatile 引用，且在发布前创建完对象，因此并发中的登录永远读到非 null 引用；</li>
     *   <li>数据库连接池与同步任务保持不变，相关配置变更提示重启；</li>
     *   <li>{@code web.*} 变化时才先启动新面板再关闭旧面板，启动失败则继续使用旧面板。</li>
     * </ul>
     */
    private ReloadOutcome reloadConfiguration() {
        synchronized (this.reloadLock) {
            if (this.closing.get()) {
                return new ReloadOutcome(false, "插件正在关闭，已忽略重载。");
            }
            if (this.database == null) {
                return new ReloadOutcome(false, "插件尚未完成初始化，请稍后再试。");
            }
            VelocityConfiguration previous = this.configuration;
            VelocityConfiguration loaded;
            VelocityMessages messages;
            try {
                loaded = VelocityConfiguration.load(this.dataDirectory, this.logger);
                messages = VelocityMessages.load(this.dataDirectory);
            } catch (Exception error) {
                this.logger.error("重新加载 config.yml/messages.yml 失败，继续使用当前配置: {}", error.getMessage(), error);
                return new ReloadOutcome(false, "重新加载配置失败: " + error.getMessage() + "（继续使用当前配置）");
            }
            VelocityMessageRenderer newRenderer = new VelocityMessageRenderer(messages, loaded.maxReasonLength());
            VelocityConsoleAudit newAudit = new VelocityConsoleAudit(loaded.maxReasonLength(), loaded.coloredAuditLogs());
            // 发布顺序：先渲染器/审计，再配置；三者都不会被写成 null。
            this.renderer = newRenderer;
            this.consoleAudit = newAudit;
            this.configuration = loaded;

            StringBuilder message = new StringBuilder("配置已重新加载");
            reloadWebServer(previous, loaded, message);
            if (previous == null || previous.databaseSettingsDifferFrom(loaded)) {
                this.logger.warn("database.* / sync.interval-ms 已变化，但连接池与同步任务不会热重载；"
                        + "请重启代理使数据库相关配置生效。");
                message.append("；数据库/同步周期变更需要重启代理后生效");
            }
            String text = message.toString();
            this.logger.info("{}。", text);
            return new ReloadOutcome(true, text + "。");
        }
    }

    private void reloadWebServer(VelocityConfiguration previous, VelocityConfiguration loaded, StringBuilder message) {
        boolean changed = VelocityConfiguration.WebOptions.needsRestart(
                previous == null ? null : previous.web(), loaded.web());
        if (!changed) {
            message.append("；web.* 未变化，管理面板保持运行");
            return;
        }
        EmbeddedWebServer old = this.webServer;
        if (!loaded.webEnabled()) {
            if (old != null) {
                old.close();
                this.webServer = null;
                message.append("；管理面板已按新配置关闭");
            } else {
                message.append("；管理面板保持关闭");
            }
            return;
        }
        EmbeddedWebServer candidate = new EmbeddedWebServer(loaded,
                new VelocityPunishmentRepository(this.database), this.logger, this.metrics);
        try {
            candidate.start();
        } catch (Exception error) {
            candidate.close();
            this.logger.error("按新配置启动管理面板失败（{}:{}），继续使用旧面板: {}",
                    loaded.webHost(), loaded.webPort(), error.getMessage(), error);
            message.append("；管理面板重启失败，继续使用旧面板");
            return;
        }
        this.webServer = candidate;
        if (old != null) {
            // 先启动新面板再关闭旧面板，端口变更期间也不会出现空窗。
            old.close();
        }
        message.append("；管理面板已在 ").append(loaded.webHost()).append(':').append(candidate.port()).append(" 重启");
    }

    /** 热重载命令的返回值（成功与否 + 面向用户的中文提示）。 */
    private record ReloadOutcome(boolean success, String message) {
    }

    /** {@code /simpmc-punish-velocity reload}，权限 {@code simpmc-punish-velocity.reload}。 */
    private final class ReloadCommand implements SimpleCommand {
        @Override
        public void execute(Invocation invocation) {
            CommandSource source = invocation.source();
            if (!source.hasPermission(RELOAD_PERMISSION)) {
                source.sendMessage(Component.text("你没有权限执行该命令（需要 " + RELOAD_PERMISSION + "）。"));
                return;
            }
            String[] arguments = invocation.arguments();
            if (arguments.length != 1 || !"reload".equalsIgnoreCase(arguments[0])) {
                source.sendMessage(Component.text("用法: /" + COMMAND_NAME + " reload"));
                return;
            }
            submit(() -> {
                ReloadOutcome outcome = reloadConfiguration();
                source.sendMessage(Component.text("[SimpMC-Punish] " + outcome.message()));
            });
        }

        @Override
        public boolean hasPermission(Invocation invocation) {
            return invocation.source().hasPermission(RELOAD_PERMISSION);
        }
    }

    private void refreshSnapshot() {
        if (this.closing.get()) {
            return;
        }
        VelocityDatabase currentDatabase = this.database;
        VelocityMessageRenderer currentRenderer = this.renderer;
        if (currentDatabase == null || currentRenderer == null) {
            return;
        }
        try {
            // 先执行便宜的变化检测，只有活动封禁集合真的变化时才做全量加载。
            VelocityDatabase.ChangeToken token = currentDatabase.loadChangeToken();
            if (token.equals(this.lastBanToken)) {
                return;
            }
            long refreshStartedAt = System.nanoTime();
            BanSnapshot loaded = currentDatabase.loadActiveBans();
            long refreshNanos = System.nanoTime() - refreshStartedAt;
            this.lastBanToken = token;
            this.metrics.snapshot(loaded.records().size(), refreshNanos);
            BanSnapshot previous = this.snapshot.getAndSet(loaded);
            for (Player player : this.proxy.getAllPlayers()) {
                String ip = remoteIp(player.getRemoteAddress());
                Optional<PunishmentRecord> oldBan = previous.find(player.getUniqueId(), ip);
                Optional<PunishmentRecord> newBan = loaded.find(player.getUniqueId(), ip);
                if (newBan.isPresent() && (oldBan.isEmpty() || oldBan.get().id() != newBan.get().id())) {
                    logPunishmentAction("同步封禁", player.getUsername(), newBan.get(), null);
                    player.disconnect(currentRenderer.banScreen(newBan.get()));
                }
            }
        } catch (Exception error) {
            logDatabaseFailure("刷新全网封禁快照", error);
        }
    }

    private void queueRefresh() {
        if (this.closing.get() || !this.refreshRunning.compareAndSet(false, true)) {
            return;
        }
        submit(this::refreshSnapshot).whenComplete((ignored, error) -> this.refreshRunning.set(false));
    }

    /** 在数据库线程池上执行任务；关闭期间或线程池已停止时安全地返回已完成的 Future。 */
    private CompletableFuture<Void> submit(Runnable task) {
        if (this.closing.get()) {
            return CompletableFuture.completedFuture(null);
        }
        try {
            return CompletableFuture.runAsync(task, this.databaseExecutor);
        } catch (RejectedExecutionException ignored) {
            return CompletableFuture.completedFuture(null);
        }
    }

    private void pruneLoginLogTimes() {
        if (this.loginLogTimes.isEmpty()) {
            return;
        }
        VelocityConfiguration currentConfiguration = this.configuration;
        long windowMs = (currentConfiguration == null ? 60L : currentConfiguration.deniedLoginRateLimitSeconds()) * 1000L;
        if (this.loginLogTimes.size() > 256) {
            long cutoff = System.currentTimeMillis() - windowMs;
            this.loginLogTimes.entrySet().removeIf(entry -> entry.getValue() < cutoff);
        }
        if (this.loginLogTimes.size() > MAX_LOGIN_LOG_ENTRIES) {
            // 兜底：极端情况下（大量不同 IP）宁可多记几条日志也不能让内存无界增长。
            this.loginLogTimes.clear();
        }
    }

    private void logDatabaseFailure(String operation, Exception error) {
        this.metrics.databaseError();
        VelocityConfiguration currentConfiguration = this.configuration;
        long rateLimitSeconds = currentConfiguration == null ? 30L : currentConfiguration.databaseErrorRateLimitSeconds();
        long now = System.currentTimeMillis();
        long last = this.lastDatabaseErrorLogAt.get();
        if (now - last < rateLimitSeconds * 1000L || !this.lastDatabaseErrorLogAt.compareAndSet(last, now)) {
            return;
        }
        this.logger.warn("{}失败: {}", operation, error.getMessage());
    }

    private void logDenied(String username, String ip, PunishmentRecord punishment) {
        VelocityConfiguration currentConfiguration = this.configuration;
        VelocityConsoleAudit currentAudit = this.consoleAudit;
        if (currentConfiguration == null || currentAudit == null
                || !currentConfiguration.logDeniedLoginAttempts()) {
            return;
        }
        String key = ip == null ? "player:" + username : "ip:" + ip;
        long now = System.currentTimeMillis();
        long windowMs = currentConfiguration.deniedLoginRateLimitSeconds() * 1000L;
        AtomicBoolean shouldLog = new AtomicBoolean();
        this.loginLogTimes.compute(key, (ignored, previous) -> {
            if (previous != null && now - previous < windowMs) {
                return previous;
            }
            shouldLog.set(true);
            return now;
        });
        if (shouldLog.get()) {
            this.logger.info(currentAudit.punishment("拒绝登录", username, punishment,
                    ip == null ? null : "IP: " + ip));
        }
    }

    private void logPunishmentAction(String action, String username, PunishmentRecord punishment, String detail) {
        VelocityConfiguration currentConfiguration = this.configuration;
        VelocityConsoleAudit currentAudit = this.consoleAudit;
        if (currentConfiguration == null || currentAudit == null || !currentConfiguration.logPunishmentActions()) {
            return;
        }
        this.logger.info(currentAudit.punishment(action, username, punishment, detail));
    }

    private void close() {
        if (!this.closing.compareAndSet(false, true)) {
            return;
        }
        ScheduledTask task = this.syncTask;
        if (task != null) {
            task.cancel();
        }
        EmbeddedWebServer web = this.webServer;
        if (web != null) {
            web.close();
        }
        VelocityDatabase currentDatabase = this.database;
        if (currentDatabase != null) {
            currentDatabase.close();
        }
        this.databaseExecutor.shutdownNow();
        try {
            if (!this.databaseExecutor.awaitTermination(5, TimeUnit.SECONDS)) {
                this.logger.warn("数据库线程池未在 5 秒内结束");
            }
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
        }
    }

    private static String remoteIp(InetSocketAddress address) {
        return address == null || address.getAddress() == null
                ? null
                : PunishmentRecord.normalizeIp(address.getAddress().getHostAddress());
    }
}