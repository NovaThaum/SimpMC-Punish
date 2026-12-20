package me.simpmc.simpmcpunish.database;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Creates and validates the punishments schema.
 *
 * <p>Both {@link DatabaseManager#initialize()} and the DAO integration tests call
 * this class, so production and tests always run against exactly the same
 * tables, columns and indexes.</p>
 */
public final class Schema {
    private static final Logger FALLBACK_LOGGER = Logger.getLogger("SimpMC-Punish");
    private static final List<IndexDefinition> INDEXES = List.of(
            new IndexDefinition("idx_punishments_target_uuid", "punishments", "target_uuid"),
            new IndexDefinition("idx_punishments_active", "punishments", "active, type"),
            new IndexDefinition("idx_punishments_expires", "punishments", "expires_at"),
            new IndexDefinition("idx_punishments_target_ip", "punishments", "target_ip"),
            new IndexDefinition("idx_punishments_banlist_page", "punishments",
                    "active, created_at, id, type, expires_at"),
            new IndexDefinition("idx_punishments_uuid_created", "punishments", "target_uuid, created_at"),
            new IndexDefinition("idx_punishments_created", "punishments", "created_at, id"),
            new IndexDefinition("idx_punishments_name_lower", "punishments", "target_name_lower, active, type"),
            new IndexDefinition("idx_punishments_cleanup", "punishments", "active, removed_at, expires_at"));

    private Schema() {
    }

    /** Creates every table and index for {@code dialect} using a fallback logger. */
    public static void create(Connection connection, SqlDialect dialect) throws SQLException {
        create(connection, dialect, FALLBACK_LOGGER);
    }

    /**
     * Creates every table and index for {@code dialect}.
     *
     * <p>Index creation failures are logged as warnings and swallowed unless the
     * failure is something other than a duplicate index (SQLite's
     * {@code IF NOT EXISTS} already makes this idempotent; MySQL has no such
     * clause).</p>
     */
    public static void create(Connection connection, SqlDialect dialect, Logger logger) throws SQLException {
        execute(connection, dialect.createPunishmentsTable());
        execute(connection, dialect.createPlayerIpsTable());
        for (IndexDefinition index : INDEXES) {
            createIndex(connection, dialect, logger, index);
        }
    }

    /**
     * Fails fast when an existing schema is missing a column this version
     * expects. This version does not migrate old schemas.
     */
    public static void validate(Connection connection) throws SQLException {
        String sql = "SELECT id, target_uuid, target_name, target_name_lower, target_ip, staff_uuid, staff_name, "
                + "type, reason, source_command, created_at, expires_at, active, removed_by_uuid, removed_by_name, "
                + "removed_at, remove_reason FROM punishments WHERE 1 = 0";
        try {
            try (PreparedStatement statement = connection.prepareStatement(sql);
                 ResultSet ignored = statement.executeQuery()) {
                // Opening the result set is enough to validate every column.
            }
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT uuid, name, ip_address, last_seen FROM player_ips WHERE 1 = 0");
                 ResultSet ignored = statement.executeQuery()) {
                // Same for the IP table.
            }
        } catch (SQLException exception) {
            throw new SQLException("数据库结构不兼容，且本版本不再自动迁移旧结构。请先备份处罚数据，"
                    + "然后重建 punishments / player_ips 表或手动迁移旧数据后再启动：" + exception.getMessage(), exception);
        }
    }

    private static void createIndex(Connection connection, SqlDialect dialect, Logger logger,
                                    IndexDefinition index) {
        String sql = dialect.createIndexSql(index.name(), index.table(), index.columns());
        try (Statement statement = connection.createStatement()) {
            statement.execute(sql);
        } catch (SQLException exception) {
            if (!dialect.isDuplicateIndexError(exception)) {
                logger.log(Level.WARNING, "创建索引 " + index.name() + " 失败: " + exception.getMessage());
            }
        }
    }

    private static void execute(Connection connection, String sql) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private record IndexDefinition(String name, String table, String columns) {
    }
}