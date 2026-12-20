package me.simpmc.simpmcpunish.database;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Verifies that the shared {@link Schema} helper builds and validates the expected schema. */
class SchemaTest {
    private Connection connection;

    @BeforeEach
    void setUp() throws Exception {
        Class.forName("org.sqlite.JDBC");
        this.connection = DriverManager.getConnection("jdbc:sqlite::memory:");
    }

    @AfterEach
    void tearDown() throws Exception {
        if (this.connection != null) {
            this.connection.close();
            this.connection = null;
        }
    }

    @Test
    void createBuildsBothTablesAndAllIndexes() throws Exception {
        Schema.create(this.connection, SqlDialect.SQLITE);

        assertEquals(2, this.count("SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' "
                + "AND name IN ('punishments', 'player_ips')"));
        assertEquals(9, this.count("SELECT COUNT(*) FROM sqlite_master WHERE type = 'index' "
                + "AND name LIKE 'idx_punishments_%'"));
    }

    @Test
    void createIsIdempotentAndTheResultValidates() throws Exception {
        Schema.create(this.connection, SqlDialect.SQLITE);
        Schema.create(this.connection, SqlDialect.SQLITE);

        Schema.validate(this.connection);

        assertEquals(9, this.count("SELECT COUNT(*) FROM sqlite_master WHERE type = 'index' "
                + "AND name LIKE 'idx_punishments_%'"));
    }

    @Test
    void validateRejectsAnIncompatibleExistingSchema() throws Exception {
        try (Statement statement = this.connection.createStatement()) {
            statement.execute("CREATE TABLE punishments (id INTEGER PRIMARY KEY)");
        }

        SQLException failure = assertThrows(SQLException.class, () -> Schema.validate(this.connection));

        assertTrue(failure.getMessage().contains("数据库结构不兼容"));
    }

    private int count(String sql) throws SQLException {
        try (Statement statement = this.connection.createStatement();
             ResultSet result = statement.executeQuery(sql)) {
            return result.next() ? result.getInt(1) : -1;
        }
    }
}