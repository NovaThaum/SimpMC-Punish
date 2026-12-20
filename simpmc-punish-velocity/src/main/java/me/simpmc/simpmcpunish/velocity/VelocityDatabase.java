package me.simpmc.simpmcpunish.velocity;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;

/**
 * 对 Paper 端写入的共享 MySQL 处罚库的只读访问。
 *
 * <p>处罚执行与 Web 面板使用两个独立的只读连接池：面板请求变慢或被打满时
 * 不会占用处罚执行（登录/切服检查）的 4 个连接配额。</p>
 */
public final class VelocityDatabase implements AutoCloseable {
    private static final int WEB_POOL_SIZE = 2;
    private static final String ACTIVE_BAN_COLUMNS =
            "id, target_uuid, target_name, target_ip, staff_name, type, reason, created_at, expires_at";
    private static final String SCHEMA_COLUMNS =
            "id, target_uuid, target_name, target_ip, staff_uuid, staff_name, type, reason, created_at, "
                    + "expires_at, active, removed_by_name, removed_at, remove_reason";

    private final HikariDataSource enforcementPool;
    private final HikariDataSource webPool;
    private final Logger logger;
    private final int queryTimeoutSeconds;
    private final String databaseLabel;
    private final AtomicReference<String> degradationReason = new AtomicReference<>();

    public VelocityDatabase(VelocityConfiguration configuration, Logger logger) {
        this.logger = Objects.requireNonNull(logger, "logger");
        if (configuration.databaseUsername().isBlank()) {
            throw new IllegalStateException(
                    "database.username 为空，无法初始化处罚数据库；请填写仅具备 SELECT 权限的只读账号");
        }
        if (configuration.databasePassword().isBlank()) {
            throw new IllegalStateException(
                    "database.password 为空，无法初始化处罚数据库；请填写只读账号的密码");
        }
        this.queryTimeoutSeconds = configuration.databaseQueryTimeoutSeconds();
        this.databaseLabel = configuration.databaseEngineLabel();
        HikariDataSource enforcement = createPool(configuration, "SimpMC-Punish-Velocity-Enforcement",
                configuration.databasePoolSize(), configuration.databaseConnectionTimeoutMs(), 1);
        HikariDataSource web;
        try {
            web = createPool(configuration, "SimpMC-Punish-Velocity-Web",
                    WEB_POOL_SIZE, Math.max(1000L, Math.min(3000L, configuration.databaseConnectionTimeoutMs())), 0);
        } catch (RuntimeException error) {
            enforcement.close();
            throw error;
        }
        this.enforcementPool = enforcement;
        this.webPool = web;
    }

    private static HikariDataSource createPool(VelocityConfiguration configuration, String poolName,
                                               int maximumPoolSize, long connectionTimeoutMs, int minimumIdle) {
        HikariConfig hikari = new HikariConfig();
        hikari.setJdbcUrl(configuration.jdbcUrl());
        hikari.setUsername(configuration.databaseUsername());
        hikari.setPassword(configuration.databasePassword());
        hikari.setMaximumPoolSize(Math.max(1, maximumPoolSize));
        hikari.setMinimumIdle(Math.min(Math.max(0, minimumIdle), Math.max(1, maximumPoolSize)));
        hikari.setConnectionTimeout(connectionTimeoutMs);
        hikari.setValidationTimeout(Math.max(250L, Math.min(3000L, connectionTimeoutMs - 250L)));
        // fail-open：数据库暂时不可用时插件仍能加载，问题通过 degraded 状态暴露给面板/日志。
        hikari.setInitializationFailTimeout(-1L);
        hikari.setReadOnly(true);
        hikari.setPoolName(poolName);
        configuration.databaseProperties().forEach(hikari::addDataSourceProperty);
        return new HikariDataSource(hikari);
    }

    /**
     * 校验处罚表包含本模块读取的全部列。
     *
     * <p>用 {@code WHERE 1 = 0} 只做元数据解析，不读取任何数据。</p>
     */
    public void validateSchema() throws SQLException {
        try (Connection connection = this.enforcementPool.getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT " + SCHEMA_COLUMNS + " FROM punishments WHERE 1 = 0")) {
            statement.setQueryTimeout(this.queryTimeoutSeconds);
            statement.executeQuery();
        }
    }

    /** 校验 SQL，供测试断言覆盖了所有读取列。 */
    static String schemaValidationSql() {
        return "SELECT " + SCHEMA_COLUMNS + " FROM punishments WHERE 1 = 0";
    }

    /** 管理面板专用连接（独立小池，避免挤占处罚执行）。 */
    public Connection getWebConnection() throws SQLException {
        return this.webPool.getConnection();
    }

    public int queryTimeoutSeconds() {
        return this.queryTimeoutSeconds;
    }

    public String databaseLabel() {
        return this.databaseLabel;
    }

    public BanSnapshot loadActiveBans() throws SQLException {
        String sql = "SELECT " + ACTIVE_BAN_COLUMNS + " FROM punishments WHERE active = 1 AND type IN "
                + PunishmentKind.BAN_TYPES_SQL + " AND (expires_at IS NULL OR expires_at > ?) "
                + "ORDER BY created_at DESC, id DESC";
        List<PunishmentRecord> records = new ArrayList<>();
        try (Connection connection = this.enforcementPool.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setQueryTimeout(this.queryTimeoutSeconds);
            statement.setLong(1, Instant.now().toEpochMilli());
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    records.add(readRecord(result, this.logger));
                }
            }
        }
        return new BanSnapshot(records);
    }

    public Optional<PunishmentRecord> findActiveBan(UUID uuid, String ipAddress) throws SQLException {
        return this.findActiveBan(uuid, ipAddress, null);
    }

    /**
     * Finds an active ban by UUID/IP first, then falls back to an exact
     * (case-insensitive) player name match.
     *
     * <p>The fallback covers proxies whose computed UUID differs from the UUID
     * written by the Paper side (offline-mode / Floodgate players). Proxy UUIDs
     * and Bukkit offline UUIDs are not guaranteed to agree, and a ban that is
     * silently ignored would be worse than matching by name.</p>
     */
    public Optional<PunishmentRecord> findActiveBan(UUID uuid, String ipAddress, String username) throws SQLException {
        Optional<PunishmentRecord> direct = this.findActiveBanDirect(uuid, ipAddress);
        if (direct.isPresent() || username == null || username.isBlank()) {
            return direct;
        }
        return this.findActiveBanByName(username);
    }

    private Optional<PunishmentRecord> findActiveBanDirect(UUID uuid, String ipAddress) throws SQLException {
        String sql = "SELECT " + ACTIVE_BAN_COLUMNS + " FROM punishments WHERE active = 1 AND ("
                + "(type IN " + PunishmentKind.PLAYER_BAN_TYPES_SQL + " AND target_uuid = ?) OR "
                + "(type IN " + PunishmentKind.IP_BAN_TYPES_SQL + " AND target_ip = ?)) "
                + "AND (expires_at IS NULL OR expires_at > ?) ORDER BY created_at DESC, id DESC LIMIT 1";
        try (Connection connection = this.enforcementPool.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setQueryTimeout(this.queryTimeoutSeconds);
            if (uuid == null) {
                statement.setNull(1, Types.VARCHAR);
            } else {
                statement.setString(1, uuid.toString());
            }
            statement.setString(2, PunishmentRecord.normalizeIp(ipAddress));
            statement.setLong(3, Instant.now().toEpochMilli());
            try (ResultSet result = statement.executeQuery()) {
                return result.next() ? Optional.of(readRecord(result, this.logger)) : Optional.empty();
            }
        }
    }

    private Optional<PunishmentRecord> findActiveBanByName(String username) throws SQLException {
        String sql = "SELECT " + ACTIVE_BAN_COLUMNS + " FROM punishments WHERE active = 1 "
                + "AND type IN " + PunishmentKind.PLAYER_BAN_TYPES_SQL + " AND target_name_lower = ? "
                + "AND (expires_at IS NULL OR expires_at > ?) ORDER BY created_at DESC, id DESC LIMIT 1";
        try (Connection connection = this.enforcementPool.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setQueryTimeout(this.queryTimeoutSeconds);
            statement.setString(1, username.trim().toLowerCase(java.util.Locale.ROOT));
            statement.setLong(2, Instant.now().toEpochMilli());
            try (ResultSet result = statement.executeQuery()) {
                return result.next() ? Optional.of(readRecord(result, this.logger)) : Optional.empty();
            }
        } catch (SQLException exception) {
            if (isMissingColumn(exception)) {
                // The Paper side has not migrated the shared database yet.
                this.logger.debug("数据库缺少 target_name_lower 列，跳过按名称回退的封禁检查。");
                return Optional.empty();
            }
            throw exception;
        }
    }

    private static boolean isMissingColumn(SQLException exception) {
        String sqlState = exception.getSQLState();
        if ("42S22".equals(sqlState) || "S0022".equals(sqlState)) {
            return true;
        }
        String message = exception.getMessage();
        if (message == null) {
            return false;
        }
        String normalized = message.toLowerCase(java.util.Locale.ROOT);
        return normalized.contains("unknown column") || normalized.contains("no such column");
    }

    /**
     * 便宜的变化检测：只有活动封禁集合发生变化时才需要全量加载。
     *
     * <p>旧实现只看 {@code COUNT/SUM(id)/MAX(id)}，对“原地修改”（例如延长到期时间、
     * 改类型、解封后又恢复）完全无感。这里额外计算内容哈希：把每条活动封禁的
     * type/target_uuid/target_ip/expires_at 拼成一个字符串再 CRC32，SUM 起来作为令牌。
     * 查询形状仍然只有一次全表聚合扫描，不读取行内容。</p>
     */
    public ChangeToken loadChangeToken() throws SQLException {
        String sql = changeTokenSql();
        try (Connection connection = this.enforcementPool.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setQueryTimeout(this.queryTimeoutSeconds);
            statement.setLong(1, Instant.now().toEpochMilli());
            try (ResultSet result = statement.executeQuery()) {
                if (result.next()) {
                    return new ChangeToken(result.getLong("c"), result.getLong("s"),
                            result.getLong("m"), result.getLong("h"));
                }
                return new ChangeToken(0L, 0L, 0L, 0L);
            }
        }
    }

    /** 变化令牌查询，供测试断言内容哈希覆盖了原地更新。 */
    static String changeTokenSql() {
        return "SELECT COUNT(*) AS c, COALESCE(SUM(id), 0) AS s, COALESCE(MAX(id), 0) AS m, "
                + "COALESCE(SUM(CRC32(CONCAT_WS('|', type, IFNULL(target_uuid, ''), "
                + "IFNULL(target_ip, ''), IFNULL(expires_at, 0)))), 0) AS h "
                + "FROM punishments WHERE active = 1 AND type IN " + PunishmentKind.BAN_TYPES_SQL
                + " AND (expires_at IS NULL OR expires_at > ?)";
    }

    /** 数据库健康检查，使用面板连接池和短超时。 */
    public boolean ping() throws SQLException {
        try (Connection connection = this.webPool.getConnection();
             PreparedStatement statement = connection.prepareStatement("SELECT 1")) {
            statement.setQueryTimeout(Math.min(2, this.queryTimeoutSeconds));
            try (ResultSet result = statement.executeQuery()) {
                return result.next();
            }
        }
    }

    public boolean degraded() {
        return this.degradationReason.get() != null;
    }

    /** 降级原因（不含 SQL 细节），供面板展示。 */
    public String degradationReason() {
        return this.degradationReason.get();
    }

    /** 标记降级；重复调用只记录一次 ERROR，避免日志刷屏。 */
    public void markDegraded(String summary, Throwable cause) {
        if (this.degradationReason.compareAndSet(null, summary)) {
            this.logger.error("处罚数据库进入降级状态：{}。处罚执行保持 fail-open，状态可在管理面板 /api/health 查看。",
                    summary, cause);
        }
    }

    /** 数据库恢复健康时清除降级标记。 */
    public void markHealthy() {
        if (this.degradationReason.getAndSet(null) != null) {
            this.logger.info("处罚数据库已恢复，降级状态已清除");
        }
    }

    /**
     * 从结果集读取一条封禁记录。
     *
     * <p>必须在读取 {@code expires_at} 后立刻调用 {@link ResultSet#wasNull()}：
     * 任何后续列读取都会覆盖 JDBC 的 null 标记（原实现因此在“永久封禁 + 有原因”
     * 时错判为 1970 年到期）。</p>
     */
    static PunishmentRecord readRecord(ResultSet result, Logger logger) throws SQLException {
        int id = result.getInt("id");
        String uuidValue = result.getString("target_uuid");
        UUID uuid = null;
        if (uuidValue != null) {
            try {
                uuid = UUID.fromString(uuidValue);
            } catch (IllegalArgumentException exception) {
                logger.warn("处罚记录 {} 的 target_uuid 无效: {}", id, uuidValue);
            }
        }
        String targetName = result.getString("target_name");
        String targetIp = PunishmentRecord.normalizeIp(result.getString("target_ip"));
        String staffName = result.getString("staff_name");
        String type = result.getString("type");
        String reason = result.getString("reason");
        long createdAt = result.getLong("created_at");
        long expiresAtValue = result.getLong("expires_at");
        boolean noExpiry = result.wasNull();
        return new PunishmentRecord(
                id,
                uuid,
                targetName,
                targetIp,
                staffName,
                type,
                reason,
                Instant.ofEpochMilli(createdAt),
                noExpiry ? null : Instant.ofEpochMilli(expiresAtValue));
    }

    @Override
    public void close() {
        this.webPool.close();
        this.enforcementPool.close();
    }

    /**
     * 活动封禁集合的变化令牌。
     *
     * @param count       活动封禁条数
     * @param idSum       活动封禁 id 之和
     * @param maxId       活动封禁最大 id
     * @param contentHash type/uuid/ip/expires_at 的内容哈希之和（CRC32）
     */
    public record ChangeToken(long count, long idSum, long maxId, long contentHash) {
    }
}
