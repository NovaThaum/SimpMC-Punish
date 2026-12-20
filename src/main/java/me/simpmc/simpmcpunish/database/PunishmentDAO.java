package me.simpmc.simpmcpunish.database;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;
import java.util.logging.Logger;
import me.simpmc.simpmcpunish.SimpMCPunish;
import me.simpmc.simpmcpunish.model.Punishment;
import me.simpmc.simpmcpunish.model.PunishmentType;
import me.simpmc.simpmcpunish.util.RateLimitedLogger;

/**
 * All punishment persistence. Every method runs on the JDBC executor exposed by
 * the injected {@link ConnectionSource}; callers never block a server thread.
 */
public class PunishmentDAO implements PunishmentRepository {
    private static final PunishmentType[] ACTIVE_BAN_TYPES = {
        PunishmentType.BAN,
        PunishmentType.TEMPBAN,
        PunishmentType.BANIP,
        PunishmentType.TEMPBANIP
    };
    private static final String SELECT_COLUMNS = "SELECT id, target_uuid, target_name, target_ip, staff_uuid, "
        + "staff_name, type, reason, source_command, created_at, expires_at, active, removed_by_uuid, "
        + "removed_by_name, removed_at, remove_reason FROM punishments";

    private final ConnectionSource source;
    private final SqlDialect dialect;
    private final Logger logger;
    private final RateLimitedLogger rateLimitedLog;

    /** Production constructor: borrows connections and the executor from the pool. */
    public PunishmentDAO(SimpMCPunish plugin, DatabaseManager databaseManager) {
        this(databaseManager, databaseManager.isMysql() ? SqlDialect.MYSQL : SqlDialect.SQLITE,
                plugin.getLogger());
    }

    /** Testable constructor: any connection source and SQL dialect. */
    public PunishmentDAO(ConnectionSource source, SqlDialect dialect, Logger logger) {
        this.source = source;
        this.dialect = dialect;
        this.logger = logger;
        this.rateLimitedLog = new RateLimitedLogger(logger, 30_000L);
    }

    // ------------------------------------------------------------------
    // Writes
    // ------------------------------------------------------------------

    public CompletableFuture<Integer> insert(Punishment punishment) {
        return this.query("写入处罚记录失败", connection -> this.insert(connection, punishment));
    }

    public CompletableFuture<int[]> insertPair(Punishment first, Punishment second) {
        return this.query("事务写入成对处罚记录失败", connection -> {
            boolean autoCommit = connection.getAutoCommit();
            connection.setAutoCommit(false);
            try {
                int firstId = this.insert(connection, first);
                int secondId = this.insert(connection, second);
                connection.commit();
                return new int[]{firstId, secondId};
            } catch (SQLException exception) {
                try {
                    connection.rollback();
                } catch (SQLException rollbackException) {
                    exception.addSuppressed(rollbackException);
                }
                throw exception;
            } finally {
                connection.setAutoCommit(autoCommit);
            }
        });
    }

    private int insert(Connection connection, Punishment punishment) throws SQLException {
        String sql = "INSERT INTO punishments "
            + "(target_uuid, target_name, target_name_lower, target_ip, staff_uuid, staff_name, type, reason, "
            + "source_command, created_at, expires_at, active) "
            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
        try (PreparedStatement statement = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            statement.setString(1, punishment.targetUuid() != null ? punishment.targetUuid().toString() : null);
            statement.setString(2, punishment.targetName());
            statement.setString(3, lower(punishment.targetName()));
            statement.setString(4, punishment.targetIp());
            statement.setString(5, punishment.staffUuid() != null ? punishment.staffUuid().toString() : null);
            statement.setString(6, punishment.staffName());
            statement.setString(7, punishment.type().name());
            statement.setString(8, punishment.reason());
            statement.setString(9, punishment.sourceCommand());
            statement.setLong(10, punishment.createdAt().toEpochMilli());
            if (punishment.expiresAt() == null) {
                statement.setNull(11, Types.BIGINT);
            } else {
                statement.setLong(11, punishment.expiresAt().toEpochMilli());
            }
            statement.setInt(12, punishment.active() ? 1 : 0);
            statement.executeUpdate();
            try (ResultSet keys = statement.getGeneratedKeys()) {
                return keys.next() ? keys.getInt(1) : -1;
            }
        }
    }

    public CompletableFuture<Integer> deactivate(UUID targetUUID, UUID removedByUUID, String removedByName,
                                                 String reason, PunishmentType... types) {
        if (types.length == 0) {
            return CompletableFuture.completedFuture(0);
        }
        String sql = "UPDATE punishments SET active = 0, removed_by_uuid = ?, removed_by_name = ?, "
            + "removed_at = ?, remove_reason = ? "
            + "WHERE target_uuid = ? AND active = 1 AND type IN (" + placeholders(types.length) + ")";
        return this.query("停用处罚记录失败", connection -> {
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                setRemoval(statement, 1, removedByUUID, removedByName, reason);
                statement.setString(5, targetUUID.toString());
                setTypes(statement, 6, types);
                return statement.executeUpdate();
            }
        });
    }

    public CompletableFuture<Integer> deactivateIp(String ipAddress, UUID removedByUUID, String removedByName,
                                                   String reason, PunishmentType... types) {
        if (ipAddress == null || types.length == 0) {
            return CompletableFuture.completedFuture(0);
        }
        String sql = "UPDATE punishments SET active = 0, removed_by_uuid = ?, removed_by_name = ?, "
            + "removed_at = ?, remove_reason = ? "
            + "WHERE target_ip = ? AND active = 1 AND type IN (" + placeholders(types.length) + ")";
        return this.query("停用 IP 处罚记录失败", connection -> {
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                setRemoval(statement, 1, removedByUUID, removedByName, reason);
                statement.setString(5, normalizeIp(ipAddress));
                setTypes(statement, 6, types);
                return statement.executeUpdate();
            }
        });
    }

    private static void setRemoval(PreparedStatement statement, int startIndex, UUID removedByUUID,
                                   String removedByName, String reason) throws SQLException {
        statement.setString(startIndex, removedByUUID != null ? removedByUUID.toString() : null);
        statement.setString(startIndex + 1, removedByName);
        statement.setLong(startIndex + 2, Instant.now().toEpochMilli());
        statement.setString(startIndex + 3, reason);
    }

    public CompletableFuture<Void> savePlayerIp(UUID uuid, String name, String ipAddress) {
        String sql = this.dialect.upsertPlayerIpSql();
        return this.source.runAsync(() -> {
            try (Connection connection = this.source.getConnection();
                 PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setString(1, uuid.toString());
                statement.setString(2, name);
                statement.setString(3, normalizeIp(ipAddress));
                statement.setLong(4, Instant.now().toEpochMilli());
                statement.executeUpdate();
            } catch (SQLException exception) {
                // A stale IP mapping must never break a login; log and continue.
                this.logger.log(Level.WARNING, "保存玩家 IP 失败", exception);
            }
        });
    }

    // ------------------------------------------------------------------
    // Reads
    // ------------------------------------------------------------------

    public CompletableFuture<Optional<Punishment>> getActiveBan(UUID targetUUID) {
        return this.getActivePunishment(targetUUID, PunishmentType.BAN, PunishmentType.TEMPBAN);
    }

    public CompletableFuture<Optional<Punishment>> getActiveMute(UUID targetUUID) {
        return this.getActivePunishment(targetUUID, PunishmentType.MUTE, PunishmentType.TEMPMUTE);
    }

    public CompletableFuture<Optional<Punishment>> getActiveIpBan(String ipAddress) {
        return this.getActiveIpPunishment(ipAddress, PunishmentType.BANIP, PunishmentType.TEMPBANIP);
    }

    public CompletableFuture<Optional<Punishment>> getActiveIpMute(String ipAddress) {
        return this.getActiveIpPunishment(ipAddress, PunishmentType.MUTEIP, PunishmentType.TEMPMUTEIP);
    }

    /**
     * Single round-trip ban check used on login: matches either the player UUID
     * or the connecting IP address.
     */
    public CompletableFuture<Optional<Punishment>> findActiveBan(UUID targetUUID, String ipAddress) {
        String sql = SELECT_COLUMNS + " WHERE active = 1 AND (expires_at IS NULL OR expires_at > ?) AND ("
            + "(type IN (?, ?) AND target_uuid = ?) OR (type IN (?, ?) AND target_ip = ?)) "
            + "ORDER BY created_at DESC, id DESC LIMIT 1";
        return this.query("读取登录封禁状态失败", connection -> {
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setLong(1, Instant.now().toEpochMilli());
                statement.setString(2, PunishmentType.BAN.name());
                statement.setString(3, PunishmentType.TEMPBAN.name());
                statement.setString(4, targetUUID == null ? "" : targetUUID.toString());
                statement.setString(5, PunishmentType.BANIP.name());
                statement.setString(6, PunishmentType.TEMPBANIP.name());
                statement.setString(7, ipAddress == null ? "" : ipAddress);
                try (ResultSet result = statement.executeQuery()) {
                    return result.next() ? Optional.of(this.mapResultSet(result)) : Optional.empty();
                }
            }
        });
    }

    private CompletableFuture<Optional<Punishment>> getActiveIpPunishment(String ipAddress, PunishmentType... types) {
        String sql = SELECT_COLUMNS + " WHERE target_ip = ? AND active = 1 "
            + "AND (expires_at IS NULL OR expires_at > ?) "
            + "AND type IN (" + placeholders(types.length) + ") "
            + "ORDER BY created_at DESC, id DESC LIMIT 1";
        return this.query("读取生效中的 IP 处罚失败", connection -> {
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setString(1, normalizeIp(ipAddress));
                statement.setLong(2, Instant.now().toEpochMilli());
                setTypes(statement, 3, types);
                try (ResultSet result = statement.executeQuery()) {
                    return result.next() ? Optional.of(this.mapResultSet(result)) : Optional.empty();
                }
            }
        });
    }

    private CompletableFuture<Optional<Punishment>> getActivePunishment(UUID targetUUID, PunishmentType... types) {
        String sql = SELECT_COLUMNS + " WHERE target_uuid = ? AND active = 1 "
            + "AND (expires_at IS NULL OR expires_at > ?) "
            + "AND type IN (" + placeholders(types.length) + ") "
            + "ORDER BY created_at DESC, id DESC LIMIT 1";
        return this.query("读取生效中的处罚失败", connection -> {
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setString(1, targetUUID.toString());
                statement.setLong(2, Instant.now().toEpochMilli());
                setTypes(statement, 3, types);
                try (ResultSet result = statement.executeQuery()) {
                    return result.next() ? Optional.of(this.mapResultSet(result)) : Optional.empty();
                }
            }
        });
    }

    public CompletableFuture<List<Punishment>> getHistory(UUID targetUUID) {
        String sql = SELECT_COLUMNS + " WHERE target_uuid = ? ORDER BY created_at DESC, id DESC LIMIT "
            + PunishmentRepository.HISTORY_LIMIT;
        return this.query("读取处罚历史失败", connection -> {
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setString(1, targetUUID.toString());
                return this.mapList(statement);
            }
        });
    }

    public CompletableFuture<List<Punishment>> getActiveWarnings(UUID targetUUID) {
        String sql = SELECT_COLUMNS + " WHERE target_uuid = ? AND active = 1 "
            + "AND (expires_at IS NULL OR expires_at > ?) AND type IN (?, ?) "
            + "ORDER BY created_at DESC, id DESC";
        return this.query("读取生效中的警告失败", connection -> {
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setString(1, targetUUID.toString());
                statement.setLong(2, Instant.now().toEpochMilli());
                statement.setString(3, PunishmentType.WARN.name());
                statement.setString(4, PunishmentType.TEMPWARN.name());
                return this.mapList(statement);
            }
        });
    }

    public CompletableFuture<Optional<Punishment>> getById(int id) {
        String sql = SELECT_COLUMNS + " WHERE id = ?";
        return this.query("读取处罚编号失败", connection -> {
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setInt(1, id);
                try (ResultSet result = statement.executeQuery()) {
                    return result.next() ? Optional.of(this.mapResultSet(result)) : Optional.empty();
                }
            }
        });
    }

    public CompletableFuture<Integer> countBySourceCommand(UUID targetUUID, String sourceCommand) {
        String sql = "SELECT COUNT(*) FROM punishments WHERE target_uuid = ? AND source_command = ?";
        return this.query("统计自定义处罚命令次数失败", connection -> {
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setString(1, targetUUID.toString());
                statement.setString(2, sourceCommand);
                try (ResultSet result = statement.executeQuery()) {
                    return result.next() ? result.getInt(1) : 0;
                }
            }
        });
    }

    public CompletableFuture<PunishmentPage> getActiveBansPage(long offset, int limit) {
        return this.getActiveBansPage(offset, limit, Set.of(ACTIVE_BAN_TYPES), SortOrder.NEWEST_FIRST);
    }

    /**
     * Paged active punishments, optionally filtered by type and sorted by a
     * whitelisted {@link SortOrder}.
     *
     * <p>An empty {@code types} set matches nothing and returns an empty page
     * without touching the database. The sort fragment always comes from the
     * enum, never from caller string concatenation.</p>
     */
    public CompletableFuture<PunishmentPage> getActiveBansPage(long offset, int limit,
                                                               Set<PunishmentType> types, SortOrder order) {
        if (offset < 0L || limit <= 0) {
            throw new IllegalArgumentException("offset 不能小于 0，limit 必须大于 0");
        }
        if (types == null || types.isEmpty()) {
            return CompletableFuture.completedFuture(new PunishmentPage(List.of(), 0));
        }
        SortOrder sortOrder = order == null ? SortOrder.NEWEST_FIRST : order;
        PunishmentType[] typeArray = types.toArray(new PunishmentType[0]);
        String filter = "active = 1 "
            + "AND (expires_at IS NULL OR expires_at > ?) "
            + "AND type IN (" + placeholders(typeArray.length) + ")";
        String sql = "SELECT page.*, totals.total_count "
            + "FROM (SELECT COUNT(*) AS total_count FROM punishments WHERE " + filter + ") totals "
            + "LEFT JOIN (SELECT * FROM punishments WHERE " + filter + " "
            + "ORDER BY " + sortOrder.orderBy() + " LIMIT ? OFFSET ?) page ON 1 = 1 "
            + "ORDER BY " + sortOrder.pageOrderBy();
        return this.query("读取生效中的封禁列表失败", connection -> {
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                long now = Instant.now().toEpochMilli();
                int nextIndex = setPageParameters(statement, 1, now, typeArray);
                nextIndex = setPageParameters(statement, nextIndex, now, typeArray);
                statement.setInt(nextIndex++, limit);
                statement.setLong(nextIndex, offset);
                List<Punishment> punishments = new ArrayList<>();
                int total = 0;
                try (ResultSet result = statement.executeQuery()) {
                    while (result.next()) {
                        total = result.getInt("total_count");
                        if (result.getObject("id") != null) {
                            punishments.add(this.mapResultSet(result));
                        }
                    }
                }
                return new PunishmentPage(punishments, total);
            }
        });
    }

    /** Resolves the still active ban UUID by exact (case-insensitive) player name. */
    public CompletableFuture<Optional<UUID>> findActiveBanTargetByName(String targetName) {
        String sql = "SELECT DISTINCT target_uuid FROM punishments WHERE target_name_lower = ? "
            + "AND active = 1 AND (expires_at IS NULL OR expires_at > ?) AND type IN (?, ?) LIMIT 2";
        return this.query("按玩家名称读取封禁 UUID 失败", connection -> {
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setString(1, lower(targetName));
                statement.setLong(2, Instant.now().toEpochMilli());
                setTypes(statement, 3, PunishmentType.BAN, PunishmentType.TEMPBAN);
                try (ResultSet result = statement.executeQuery()) {
                    if (!result.next()) {
                        return Optional.empty();
                    }
                    UUID targetUUID = UUID.fromString(result.getString("target_uuid"));
                    if (result.next()) {
                        throw new IllegalStateException("同名封禁对应多个 UUID，请使用 /unban <UUID>：" + targetName);
                    }
                    return Optional.of(targetUUID);
                }
            }
        });
    }

    public CompletableFuture<Optional<String>> getPlayerIp(UUID uuid) {
        String sql = "SELECT ip_address FROM player_ips WHERE uuid = ?";
        return this.query("读取玩家 IP 失败", connection -> {
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setString(1, uuid.toString());
                try (ResultSet result = statement.executeQuery()) {
                    if (!result.next()) {
                        return Optional.empty();
                    }
                    String stored = result.getString("ip_address");
                    return stored == null ? Optional.empty() : Optional.of(normalizeIp(stored));
                }
            }
        });
    }

    public CompletableFuture<Optional<String>> getActiveIpBanByUUID(UUID targetUUID) {
        return this.getActiveIpByUUID(targetUUID, PunishmentType.BANIP, PunishmentType.TEMPBANIP,
            "按 UUID 读取生效中的 IP 封禁失败");
    }

    public CompletableFuture<Optional<String>> getActiveIpMuteByUUID(UUID targetUUID) {
        return this.getActiveIpByUUID(targetUUID, PunishmentType.MUTEIP, PunishmentType.TEMPMUTEIP,
            "按 UUID 读取生效中的 IP 禁言失败");
    }

    private CompletableFuture<Optional<String>> getActiveIpByUUID(UUID targetUUID, PunishmentType firstType,
                                                                  PunishmentType secondType, String logMessage) {
        String sql = "SELECT target_ip FROM punishments WHERE target_uuid = ? AND active = 1 "
            + "AND target_ip IS NOT NULL AND (expires_at IS NULL OR expires_at > ?) AND type IN (?, ?) "
            + "ORDER BY created_at DESC, id DESC LIMIT 1";
        return this.query(logMessage, connection -> {
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setString(1, targetUUID.toString());
                statement.setLong(2, Instant.now().toEpochMilli());
                statement.setString(3, firstType.name());
                statement.setString(4, secondType.name());
                try (ResultSet result = statement.executeQuery()) {
                    if (!result.next()) {
                        return Optional.empty();
                    }
                    String stored = result.getString("target_ip");
                    return stored == null ? Optional.empty() : Optional.of(normalizeIp(stored));
                }
            }
        });
    }

    // ------------------------------------------------------------------
    // Maintenance
    // ------------------------------------------------------------------

    /** Marks expired punishments inactive. */
    public CompletableFuture<Integer> cleanupExpired() {
        // Expired rows stay in the table forever: only the active flag and the
        // system marker change. Retention pruning explicitly excludes the marker.
        String sql = "UPDATE punishments SET active = 0, removed_by_uuid = NULL, removed_by_name = NULL, "
            + "removed_at = ?, remove_reason = ? "
            + "WHERE active = 1 AND expires_at IS NOT NULL AND expires_at <= ?";
        return this.query("清理已过期处罚失败", connection -> {
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                long now = Instant.now().toEpochMilli();
                statement.setLong(1, now);
                statement.setString(2, Punishment.SYSTEM_EXPIRED_REASON);
                statement.setLong(3, now);
                return statement.executeUpdate();
            }
        });
    }

    /**
     * Deletes a bounded batch of long-inactive records so the table cannot grow
     * without bound. Returns the number of deleted rows.
     */
    public CompletableFuture<Integer> pruneInactive(Instant olderThan, int limit) {
        if (limit <= 0) {
            return CompletableFuture.completedFuture(0);
        }
        String sql = this.dialect.pruneInactiveSql();
        return this.query("清理历史处罚记录失败", connection -> {
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setLong(1, olderThan.toEpochMilli());
                statement.setString(2, Punishment.SYSTEM_EXPIRED_REASON);
                statement.setInt(3, limit);
                return statement.executeUpdate();
            }
        });
    }

    // ------------------------------------------------------------------
    // Mapping helpers
    // ------------------------------------------------------------------

    private List<Punishment> mapList(PreparedStatement statement) throws SQLException {
        List<Punishment> punishments = new ArrayList<>();
        try (ResultSet result = statement.executeQuery()) {
            while (result.next()) {
                punishments.add(this.mapResultSet(result));
            }
        }
        return punishments;
    }

    private Punishment mapResultSet(ResultSet result) throws SQLException {
        int id = result.getInt("id");
        UUID targetUuid = parseUuid(result.getString("target_uuid"));
        String targetName = result.getString("target_name");
        String targetIp = result.getString("target_ip");
        UUID staffUuid = parseUuid(result.getString("staff_uuid"));
        String staffName = result.getString("staff_name");
        PunishmentType type = parseType(result.getString("type"));
        String reason = result.getString("reason");
        String sourceCommand = result.getString("source_command");
        Instant createdAt = Instant.ofEpochMilli(result.getLong("created_at"));
        long expiresAt = result.getLong("expires_at");
        boolean noExpiry = result.wasNull();
        Instant expires = noExpiry ? null : Instant.ofEpochMilli(expiresAt);
        boolean active = result.getInt("active") == 1;
        UUID removedByUuid = parseUuid(result.getString("removed_by_uuid"));
        String removedByName = result.getString("removed_by_name");
        long removedAt = result.getLong("removed_at");
        boolean notRemoved = result.wasNull();
        Instant removed = notRemoved ? null : Instant.ofEpochMilli(removedAt);
        String removeReason = result.getString("remove_reason");
        return new Punishment(id, targetUuid, targetName, targetIp, staffUuid, staffName, type, reason,
                sourceCommand, createdAt, expires, active, removedByUuid, removedByName, removed, removeReason);
    }

    private static UUID parseUuid(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private static PunishmentType parseType(String value) {
        if (value == null) {
            return PunishmentType.KICK;
        }
        try {
            return PunishmentType.valueOf(value);
        } catch (IllegalArgumentException ignored) {
            return PunishmentType.KICK;
        }
    }

    private static String lower(String value) {
        return value == null ? null : value.toLowerCase(Locale.ROOT);
    }

    /** Normalises IPv4-mapped IPv6 addresses so cache keys and queries match. */
    public static String normalizeIp(String ipAddress) {
        return PunishmentRepository.normalizeIp(ipAddress);
    }

    private static String placeholders(int count) {
        StringBuilder placeholders = new StringBuilder();
        for (int i = 0; i < count; ++i) {
            if (i > 0) {
                placeholders.append(", ");
            }
            placeholders.append("?");
        }
        return placeholders.toString();
    }

    private static void setTypes(PreparedStatement statement, int startIndex, PunishmentType... types) throws SQLException {
        for (int i = 0; i < types.length; ++i) {
            statement.setString(startIndex + i, types[i].name());
        }
    }

    private static int setPageParameters(PreparedStatement statement, int startIndex, long now,
                                         PunishmentType[] types) throws SQLException {
        statement.setLong(startIndex++, now);
        setTypes(statement, startIndex, types);
        return startIndex + types.length;
    }

    @FunctionalInterface
    private interface SqlWork<T> {
        T run(Connection connection) throws SQLException;
    }

    private <T> CompletableFuture<T> query(String logMessage, SqlWork<T> work) {
        return this.source.supplyAsync(() -> {
            try (Connection connection = this.source.getConnection()) {
                return work.run(connection);
            } catch (SQLException exception) {
                this.rateLimitedLog.error("dao:" + logMessage, logMessage, exception);
                throw new RuntimeException(exception);
            }
        });
    }

    public record PunishmentPage(List<Punishment> punishments, int total) {
        public PunishmentPage {
            punishments = List.copyOf(punishments);
            if (total < 0) {
                throw new IllegalArgumentException("total 不能小于 0");
            }
        }
    }
}
