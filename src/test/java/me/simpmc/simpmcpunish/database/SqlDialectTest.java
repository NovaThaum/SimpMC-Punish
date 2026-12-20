package me.simpmc.simpmcpunish.database;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.SQLException;
import org.junit.jupiter.api.Test;

/** Pure assertions on the dialect-specific SQL, no database required. */
class SqlDialectTest {
    private static final String[] PUNISHMENT_COLUMNS = {
        "id", "target_uuid", "target_name", "target_name_lower", "target_ip", "staff_uuid", "staff_name",
        "type", "reason", "source_command", "created_at", "expires_at", "active", "removed_by_uuid",
        "removed_by_name", "removed_at", "remove_reason"
    };

    @Test
    void mysqlDdlUsesAutoIncrementAndUtf8mb4() {
        String ddl = SqlDialect.MYSQL.createPunishmentsTable();

        assertTrue(ddl.contains("AUTO_INCREMENT"));
        assertTrue(ddl.contains("DEFAULT CHARSET=utf8mb4"));
        assertFalse(ddl.contains("AUTOINCREMENT"));
    }

    @Test
    void sqliteDdlUsesAutoincrement() {
        String ddl = SqlDialect.SQLITE.createPunishmentsTable();

        assertTrue(ddl.contains("AUTOINCREMENT"));
        assertFalse(ddl.contains("AUTO_INCREMENT"));
        assertFalse(ddl.contains("CHARSET"));
    }

    @Test
    void punishmentsDdlContainsEveryColumn() {
        for (SqlDialect dialect : SqlDialect.values()) {
            String ddl = dialect.createPunishmentsTable();
            for (String column : PUNISHMENT_COLUMNS) {
                assertTrue(ddl.contains(column), dialect + " DDL is missing column " + column);
            }
        }
    }

    @Test
    void playerIpsDdlContainsEveryColumn() {
        for (SqlDialect dialect : SqlDialect.values()) {
            String ddl = dialect.createPlayerIpsTable();
            for (String column : new String[]{"uuid", "name", "ip_address", "last_seen"}) {
                assertTrue(ddl.contains(column), dialect + " player_ips DDL is missing column " + column);
            }
        }
    }

    @Test
    void mysqlPruneInactiveWrapsTheSubqueryInADerivedTable() {
        String sql = SqlDialect.MYSQL.pruneInactiveSql();

        assertTrue(sql.contains("FROM (SELECT id FROM punishments"));
        assertTrue(sql.contains(") prunable"));
        assertTrue(sql.contains("LIMIT ?"));
    }

    @Test
    void sqlitePruneInactiveHasNoDerivedTableWrapper() {
        String sql = SqlDialect.SQLITE.pruneInactiveSql();

        assertFalse(sql.contains("prunable"));
        assertTrue(sql.startsWith("DELETE FROM punishments WHERE id IN ("));
        assertTrue(sql.contains("LIMIT ?"));
    }

    @Test
    void sqliteCreateIndexSqlUsesIfNotExists() {
        String sql = SqlDialect.SQLITE.createIndexSql("idx_test", "punishments", "target_uuid");

        assertTrue(sql.contains("CREATE INDEX IF NOT EXISTS"));
        assertTrue(sql.contains("idx_test ON punishments(target_uuid)"));
    }

    @Test
    void mysqlCreateIndexSqlOmitsIfNotExists() {
        String sql = SqlDialect.MYSQL.createIndexSql("idx_test", "punishments", "target_uuid");

        assertFalse(sql.contains("IF NOT EXISTS"));
        assertTrue(sql.contains("CREATE INDEX idx_test ON punishments(target_uuid)"));
    }

    @Test
    void upsertPlayerIpSqlMatchesTheDialect() {
        assertTrue(SqlDialect.MYSQL.upsertPlayerIpSql().contains("ON DUPLICATE KEY UPDATE"));
        assertTrue(SqlDialect.SQLITE.upsertPlayerIpSql().contains("INSERT OR REPLACE INTO player_ips"));
    }

    @Test
    void duplicateIndexErrorIsDetectedBySqlState() {
        for (SqlDialect dialect : SqlDialect.values()) {
            assertTrue(dialect.isDuplicateIndexError(new SQLException("boom", "X0Y32")), dialect.name());
            assertTrue(dialect.isDuplicateIndexError(new SQLException("boom", "42S01")), dialect.name());
        }
    }

    @Test
    void duplicateIndexErrorIsDetectedByMessageVariant() {
        for (SqlDialect dialect : SqlDialect.values()) {
            assertTrue(dialect.isDuplicateIndexError(
                    new SQLException("Duplicate key name 'idx_punishments_target_uuid'")), dialect.name());
            assertTrue(dialect.isDuplicateIndexError(
                    new SQLException("Index ALREADY EXISTS")), dialect.name());
        }
    }

    @Test
    void unrelatedErrorsAreNotTreatedAsDuplicateIndexes() {
        for (SqlDialect dialect : SqlDialect.values()) {
            assertFalse(dialect.isDuplicateIndexError(new SQLException("connection refused", "08001")),
                    dialect.name());
            assertFalse(dialect.isDuplicateIndexError(new SQLException("no such column: target_uuid")),
                    dialect.name());
            assertFalse(dialect.isDuplicateIndexError(new SQLException((String) null)), dialect.name());
        }
    }
}