package me.simpmc.simpmcpunish.database;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import java.io.File;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.logging.Level;
import me.simpmc.simpmcpunish.SimpMCPunish;
import org.bukkit.configuration.ConfigurationSection;

/**
 * Owns the database connection pool and the dedicated JDBC executor. The schema
 * itself (DDL, indexes, validation) lives in {@link Schema} and the
 * dialect-specific SQL in {@link SqlDialect}.
 *
 * <p>All blocking JDBC work must run on {@link #supplyAsync(Supplier)}, never on
 * the common ForkJoinPool and never on a server tick thread.</p>
 */
public class DatabaseManager implements ConnectionSource {
    private final SimpMCPunish plugin;
    private final ExecutorService executor;
    private final AtomicInteger threadCounter = new AtomicInteger();
    private volatile HikariDataSource dataSource;
    private volatile String databaseType = "sqlite";
    private volatile int poolSize;
    private volatile boolean initialized;

    public DatabaseManager(SimpMCPunish plugin) {
        this.plugin = plugin;
        int configured = Math.max(2, Math.min(32, plugin.getConfig().getInt("database.pool-size", 5)));
        // Two extra workers so threads blocked in Hikari#getConnection cannot starve
        // every other database task while the pool is momentarily exhausted.
        this.executor = Executors.newFixedThreadPool(Math.min(34, configured + 2), runnable -> {
            Thread thread = new Thread(runnable, "SimpMC-Punish-DB-" + this.threadCounter.incrementAndGet());
            thread.setDaemon(true);
            thread.setPriority(Thread.NORM_PRIORITY - 1);
            return thread;
        });
    }

    public boolean initialize() {
        this.databaseType = this.plugin.getConfig().getString("database.type", "sqlite").toLowerCase(Locale.ROOT);
        this.plugin.getLogger().info("正在初始化数据库类型: " + this.databaseType);
        try {
            HikariConfig config = switch (this.databaseType) {
                case "mysql" -> this.initializeMySQL();
                case "sqlite" -> this.initializeSQLite();
                default -> {
                    this.plugin.getLogger().warning("未知数据库类型 '" + this.databaseType + "'，已回退到 SQLite");
                    this.databaseType = "sqlite";
                    yield this.initializeSQLite();
                }
            };
            HikariDataSource dataSource = new HikariDataSource(config);
            this.dataSource = dataSource;
            this.poolSize = dataSource.getMaximumPoolSize();
            try (Connection connection = dataSource.getConnection()) {
                Schema.create(connection, this.dialect(), this.plugin.getLogger());
                Schema.validate(connection);
            }
            this.initialized = true;
            this.plugin.getLogger().info("数据库连接池已初始化（" + this.databaseType.toUpperCase(Locale.ROOT) + "）");
            return true;
        } catch (Exception exception) {
            this.plugin.getLogger().log(Level.SEVERE, "初始化数据库失败，插件将停止启用以避免使用不可靠的数据", exception);
            this.closeDataSource();
            this.initialized = false;
            return false;
        }
    }

    private HikariConfig initializeSQLite() {
        File dataFolder = this.plugin.getDataFolder();
        File dbFile = new File(dataFolder, "data");
        try {
            Class.forName("org.sqlite.JDBC");
        } catch (ClassNotFoundException exception) {
            throw new IllegalStateException("未找到 SQLite JDBC 驱动！", exception);
        }
        File legacyFile = new File(dataFolder, "punishments.db");
        if (legacyFile.exists()) {
            this.plugin.getLogger().warning("检测到旧版数据库文件 punishments.db。本版本不再自动迁移旧数据，"
                    + "请手动迁移其中的处罚记录，或在确认无需保留后删除该文件。");
        }
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl("jdbc:sqlite:" + dbFile.getAbsolutePath());
        config.setPoolName("SimpMC-Punish-SQLite-Pool");
        config.setMaximumPoolSize(Math.max(2, this.plugin.getConfig().getInt("database.pool-size", 5)));
        config.setMinimumIdle(1);
        config.setConnectionTimeout(Math.max(1000L, this.plugin.getConfig().getLong("database.connection-timeout-ms", 3000L)));
        config.setIdleTimeout(600000L);
        config.setMaxLifetime(1800000L);
        config.addDataSourceProperty("journal_mode", "WAL");
        config.addDataSourceProperty("busy_timeout", "5000");
        config.addDataSourceProperty("synchronous", "NORMAL");
        config.addDataSourceProperty("cache_size", "-20000");
        config.addDataSourceProperty("foreign_keys", "ON");
        return config;
    }

    private HikariConfig initializeMySQL() {
        String host = this.plugin.getConfig().getString("database.mysql.host", "localhost");
        int port = this.plugin.getConfig().getInt("database.mysql.port", 3306);
        String database = this.plugin.getConfig().getString("database.mysql.database", "simpmc-punish");
        String username = this.plugin.getConfig().getString("database.mysql.username", "");
        String password = this.plugin.getConfig().getString("database.mysql.password", "");
        if (username.isBlank()) {
            throw new IllegalStateException("database.mysql.username 不能为空");
        }
        try {
            Class.forName("com.mysql.cj.jdbc.Driver");
        } catch (ClassNotFoundException exception) {
            throw new IllegalStateException("未找到 MySQL JDBC 驱动！", exception);
        }
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl("jdbc:mysql://" + host + ":" + port + "/" + database);
        config.setUsername(username);
        config.setPassword(password);
        config.setPoolName("SimpMC-Punish-MySQL-Pool");
        config.setMaximumPoolSize(Math.max(2, this.plugin.getConfig().getInt("database.pool-size", 10)));
        config.setMinimumIdle(2);
        config.setConnectionTimeout(Math.max(1000L, this.plugin.getConfig().getLong("database.connection-timeout-ms", 3000L)));
        config.setIdleTimeout(600000L);
        config.setMaxLifetime(1800000L);
        config.addDataSourceProperty("cachePrepStmts", "true");
        config.addDataSourceProperty("prepStmtCacheSize", "250");
        config.addDataSourceProperty("prepStmtCacheSqlLimit", "2048");
        config.addDataSourceProperty("useServerPrepStmts", "true");
        config.addDataSourceProperty("useLocalSessionState", "true");
        config.addDataSourceProperty("rewriteBatchedStatements", "true");
        config.addDataSourceProperty("cacheResultSetMetadata", "true");
        config.addDataSourceProperty("cacheServerConfiguration", "true");
        config.addDataSourceProperty("elideSetAutoCommits", "true");
        config.addDataSourceProperty("maintainTimeStats", "false");
        config.addDataSourceProperty("characterEncoding", "UTF-8");
        config.addDataSourceProperty("connectionCollation", "utf8mb4_unicode_ci");
        ConfigurationSection properties = this.plugin.getConfig().getConfigurationSection("database.mysql.properties");
        if (properties != null) {
            for (String key : properties.getKeys(false)) {
                Object value = properties.get(key);
                if (value != null) {
                    config.addDataSourceProperty(key, String.valueOf(value));
                }
            }
        }
        return config;
    }

    private SqlDialect dialect() {
        return this.isMysql() ? SqlDialect.MYSQL : SqlDialect.SQLITE;
    }

    @Override
    public Connection getConnection() throws SQLException {
        HikariDataSource current = this.dataSource;
        if (current == null || current.isClosed()) {
            throw new SQLException("数据库尚未初始化");
        }
        return current.getConnection();
    }

    /** Runs a blocking JDBC supplier on the dedicated database executor. */
    @Override
    public <T> CompletableFuture<T> supplyAsync(Supplier<T> supplier) {
        return CompletableFuture.supplyAsync(supplier, this.executor);
    }

    /** Runs a blocking JDBC action on the dedicated database executor. */
    @Override
    public CompletableFuture<Void> runAsync(Runnable runnable) {
        return CompletableFuture.runAsync(runnable, this.executor);
    }

    /** Returns the JDBC executor (for callers that need {@code thenApplyAsync}). */
    public ExecutorService getExecutor() {
        return this.executor;
    }

    public boolean isConnected() {
        HikariDataSource current = this.dataSource;
        return this.initialized && current != null && !current.isClosed();
    }

    public boolean isMysql() {
        return "mysql".equalsIgnoreCase(this.databaseType);
    }

    public String getDatabaseType() {
        return this.databaseType;
    }

    /** Configured maximum pool size of the live Hikari pool. */
    public int getPoolSize() {
        return this.poolSize;
    }

    /** Maximum time a caller waits for a pooled connection, in milliseconds. */
    public long getConnectionTimeoutMillis() {
        HikariDataSource current = this.dataSource;
        if (current != null) {
            return current.getConnectionTimeout();
        }
        return Math.max(1000L,
                this.plugin.getConfig().getLong("database.connection-timeout-ms", 3000L));
    }

    /**
     * Number of database tasks waiting for a worker thread; {@code -1} when the
     * executor is not a fixed thread pool (defensive, should not happen).
     */
    public int executorQueueDepth() {
        ExecutorService current = this.executor;
        return current instanceof ThreadPoolExecutor pool ? pool.getQueue().size() : -1;
    }

    /**
     * Snapshot of the Hikari pool counters, read from the pool's MBean without
     * touching the database. Missing/degraded pools report zeroes.
     */
    public PoolStats poolStats() {
        HikariDataSource current = this.dataSource;
        if (current == null || current.isClosed()) {
            return PoolStats.EMPTY;
        }
        HikariPoolMXBean bean = current.getHikariPoolMXBean();
        if (bean == null) {
            return PoolStats.EMPTY;
        }
        return new PoolStats(bean.getActiveConnections(), bean.getIdleConnections(),
                bean.getTotalConnections(), bean.getThreadsAwaitingConnection());
    }

    /** Immutable pool counter snapshot used by diagnostics. */
    public record PoolStats(int activeConnections, int idleConnections, int totalConnections,
                            int threadsAwaitingConnection) {
        static final PoolStats EMPTY = new PoolStats(0, 0, 0, 0);
    }

    public void shutdown() {
        this.initialized = false;
        this.executor.shutdownNow();
        try {
            if (!this.executor.awaitTermination(10L, TimeUnit.SECONDS)) {
                this.plugin.getLogger().warning("数据库任务未在 10 秒内结束，仍将关闭连接池。");
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
        this.closeDataSource();
    }

    private void closeDataSource() {
        HikariDataSource current = this.dataSource;
        this.dataSource = null;
        if (current != null && !current.isClosed()) {
            try {
                current.close();
                this.plugin.getLogger().info("数据库连接池已关闭。");
            } catch (RuntimeException exception) {
                this.plugin.getLogger().log(Level.WARNING, "关闭数据库连接池失败", exception);
            }
        }
    }
}
