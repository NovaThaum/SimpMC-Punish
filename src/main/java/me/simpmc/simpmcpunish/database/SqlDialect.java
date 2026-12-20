package me.simpmc.simpmcpunish.database;

import java.sql.SQLException;
import java.util.Locale;

/**
 * Every SQL fragment whose text depends on the database engine.
 *
 * <p>The DDL, indexes and statements are byte-for-byte identical to the SQL that
 * used to live inline in {@link DatabaseManager} and
 * {@link PunishmentDAO}; moving them here only makes the dialect explicit and
 * keeps both production and tests on the same schema.</p>
 */
public enum SqlDialect {
    SQLITE("AUTOINCREMENT", "TEXT", "INTEGER", ""),
    MYSQL("AUTO_INCREMENT", "VARCHAR(255)", "BIGINT", " DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci");

    private static final String CREATE_PUNISHMENTS_TABLE = """
            CREATE TABLE IF NOT EXISTS punishments (
                id INTEGER PRIMARY KEY %s,
                target_uuid %s NOT NULL,
                target_name %s NOT NULL,
                target_name_lower %s,
                target_ip %s,
                staff_uuid %s,
                staff_name %s NOT NULL,
                type %s NOT NULL,
                reason TEXT,
                source_command %s,
                created_at %s NOT NULL,
                expires_at %s,
                active TINYINT NOT NULL DEFAULT 1,
                removed_by_uuid %s,
                removed_by_name %s,
                removed_at %s,
                remove_reason TEXT
            )%s
            """;
    private static final String CREATE_PLAYER_IPS_TABLE = """
            CREATE TABLE IF NOT EXISTS player_ips (
                uuid %s PRIMARY KEY,
                name %s NOT NULL,
                ip_address %s NOT NULL,
                last_seen %s NOT NULL
            )%s
            """;

    private final String autoIncrement;
    private final String textType;
    private final String bigintType;
    private final String tableOptions;

    SqlDialect(String autoIncrement, String textType, String bigintType, String tableOptions) {
        this.autoIncrement = autoIncrement;
        this.textType = textType;
        this.bigintType = bigintType;
        this.tableOptions = tableOptions;
    }

    /** {@code CREATE TABLE punishments} for this dialect. */
    public String createPunishmentsTable() {
        return CREATE_PUNISHMENTS_TABLE.formatted(this.autoIncrement, this.textType, this.textType,
                this.textType, this.textType, this.textType, this.textType, this.textType, this.textType,
                this.bigintType, this.bigintType, this.textType, this.textType, this.bigintType,
                this.tableOptions);
    }

    /** {@code CREATE TABLE player_ips} for this dialect. */
    public String createPlayerIpsTable() {
        return CREATE_PLAYER_IPS_TABLE.formatted(this.textType, this.textType, this.textType,
                this.bigintType, this.tableOptions);
    }

    /**
     * Index creation. SQLite supports {@code IF NOT EXISTS} and therefore does
     * not need the duplicate-index handling; MySQL has no such clause.
     */
    public String createIndexSql(String indexName, String table, String columns) {
        String prefix = this == MYSQL ? "CREATE INDEX " : "CREATE INDEX IF NOT EXISTS ";
        return prefix + indexName + " ON " + table + "(" + columns + ")";
    }

    /** Upsert used by {@link PunishmentDAO#savePlayerIp}. */
    public String upsertPlayerIpSql() {
        return this == MYSQL
                ? "INSERT INTO player_ips (uuid, name, ip_address, last_seen) VALUES (?, ?, ?, ?) "
                    + "ON DUPLICATE KEY UPDATE name = VALUES(name), ip_address = VALUES(ip_address), last_seen = VALUES(last_seen)"
                : "INSERT OR REPLACE INTO player_ips (uuid, name, ip_address, last_seen) VALUES (?, ?, ?, ?)";
    }

    /** Bounded delete used by {@link PunishmentDAO#pruneInactive}. */
    public String pruneInactiveSql() {
        // Never delete bans that simply reached their duration; only records that
        // staff explicitly lifted are retention candidates.
        String filter = "active = 0 AND removed_at IS NOT NULL AND removed_at < ? "
                + "AND (remove_reason IS NULL OR remove_reason <> ?) ";
        return this == MYSQL
                ? "DELETE FROM punishments WHERE id IN ("
                    + "SELECT id FROM (SELECT id FROM punishments WHERE " + filter
                    + "LIMIT ?) prunable)"
                : "DELETE FROM punishments WHERE id IN ("
                    + "SELECT id FROM punishments WHERE " + filter + "LIMIT ?)";
    }

    /** True when an index-creation failure merely means the index already exists. */
    public boolean isDuplicateIndexError(SQLException exception) {
        String sqlState = exception.getSQLState();
        if ("X0Y32".equals(sqlState) || "42S01".equals(sqlState)) {
            return true;
        }
        String message = exception.getMessage();
        if (message == null) {
            return false;
        }
        String normalized = message.toLowerCase(Locale.ROOT);
        return normalized.contains("duplicate") || normalized.contains("already exists");
    }
}
