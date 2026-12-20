package me.simpmc.simpmcpunish.database;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import java.util.logging.Logger;
import me.simpmc.simpmcpunish.model.Punishment;
import me.simpmc.simpmcpunish.model.PunishmentType;

/**
 * Test harness for {@link PunishmentDAO}.
 *
 * <p>SQLite's {@code :memory:} database lives per connection, so the harness
 * keeps exactly one pinned connection open for the whole test and hands the DAO
 * a close-suppressing proxy of it through an inline {@link ConnectionSource}
 * (the DAO closes what it borrows, exactly as it does with a pooled connection).
 * Every DAO future therefore completes synchronously and the tests can assert
 * straight after {@code join()}.</p>
 */
class SqliteTestSupport implements ConnectionSource {
    static final UUID STAFF_UUID = UUID.fromString("00000000-0000-0000-0000-0000000000aa");
    static final Logger LOGGER = Logger.getLogger("SimpMC-Punish-Test");

    Connection connection;
    PunishmentDAO dao;
    private Connection borrowedConnection;

    void openDatabase() throws Exception {
        Class.forName("org.sqlite.JDBC");
        this.connection = DriverManager.getConnection("jdbc:sqlite::memory:");
        Schema.create(this.connection, SqlDialect.SQLITE);
        this.borrowedConnection = nonClosingProxy(this.connection);
        this.dao = new PunishmentDAO(this, SqlDialect.SQLITE, LOGGER);
    }

    void closeDatabase() throws SQLException {
        this.borrowedConnection = null;
        if (this.connection != null) {
            this.connection.close();
            this.connection = null;
        }
    }

    @Override
    public Connection getConnection() {
        return this.borrowedConnection;
    }

    @Override
    public <T> CompletableFuture<T> supplyAsync(Supplier<T> work) {
        try {
            return CompletableFuture.completedFuture(work.get());
        } catch (Throwable failure) {
            return CompletableFuture.failedFuture(failure);
        }
    }

    @Override
    public CompletableFuture<Void> runAsync(Runnable work) {
        try {
            work.run();
            return CompletableFuture.completedFuture(null);
        } catch (Throwable failure) {
            return CompletableFuture.failedFuture(failure);
        }
    }

    /**
     * Wraps the pinned connection so the DAO's try-with-resources does not close
     * the only connection that owns the in-memory database.
     */
    private static Connection nonClosingProxy(Connection delegate) {
        return (Connection) Proxy.newProxyInstance(
                Connection.class.getClassLoader(),
                new Class<?>[]{Connection.class},
                (proxy, method, arguments) -> {
                    if (method.getName().equals("close") && method.getParameterCount() == 0) {
                        return null;
                    }
                    try {
                        return method.invoke(delegate, arguments);
                    } catch (InvocationTargetException invocation) {
                        throw invocation.getCause();
                    }
                });
    }

    // ------------------------------------------------------------------
    // Fixture builders
    // ------------------------------------------------------------------

    static Punishment playerPunishment(UUID targetUuid, String targetName, PunishmentType type,
                                       Instant createdAt, Instant expiresAt) {
        return playerPunishment(targetUuid, targetName, type, createdAt, expiresAt, "custom:test");
    }

    static Punishment playerPunishment(UUID targetUuid, String targetName, PunishmentType type,
                                       Instant createdAt, Instant expiresAt, String sourceCommand) {
        return Punishment.create(targetUuid, targetName, null, STAFF_UUID, "Staff", type, "reason",
                sourceCommand, createdAt, expiresAt);
    }

    static Punishment ipPunishment(UUID targetUuid, String targetName, String targetIp, PunishmentType type,
                                   Instant createdAt, Instant expiresAt) {
        return Punishment.create(targetUuid, targetName, targetIp, STAFF_UUID, "Staff", type, "reason",
                "custom:test", createdAt, expiresAt);
    }

    // ------------------------------------------------------------------
    // Insert / query helpers
    // ------------------------------------------------------------------

    int insert(Punishment punishment) {
        return this.dao.insert(punishment).join();
    }

    int countRows(String table) throws SQLException {
        try (Statement statement = this.connection.createStatement();
             ResultSet result = statement.executeQuery("SELECT COUNT(*) FROM " + table)) {
            return result.next() ? result.getInt(1) : -1;
        }
    }

    boolean active(int id) throws SQLException {
        try (PreparedStatement statement = this.connection.prepareStatement(
                "SELECT active FROM punishments WHERE id = ?")) {
            statement.setInt(1, id);
            try (ResultSet result = statement.executeQuery()) {
                return result.next() && result.getInt("active") == 1;
            }
        }
    }

    boolean rowExists(int id) throws SQLException {
        try (PreparedStatement statement = this.connection.prepareStatement(
                "SELECT 1 FROM punishments WHERE id = ?")) {
            statement.setInt(1, id);
            try (ResultSet result = statement.executeQuery()) {
                return result.next();
            }
        }
    }

    String textColumn(int id, String column) throws SQLException {
        try (PreparedStatement statement = this.connection.prepareStatement(
                "SELECT " + column + " FROM punishments WHERE id = ?")) {
            statement.setInt(1, id);
            try (ResultSet result = statement.executeQuery()) {
                return result.next() ? result.getString(1) : null;
            }
        }
    }

    Long numericColumn(int id, String column) throws SQLException {
        try (PreparedStatement statement = this.connection.prepareStatement(
                "SELECT " + column + " FROM punishments WHERE id = ?")) {
            statement.setInt(1, id);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) {
                    return null;
                }
                long value = result.getLong(1);
                return result.wasNull() ? null : value;
            }
        }
    }

    void setRemovedAt(int id, Instant removedAt) throws SQLException {
        try (PreparedStatement statement = this.connection.prepareStatement(
                "UPDATE punishments SET removed_at = ? WHERE id = ?")) {
            statement.setLong(1, removedAt.toEpochMilli());
            statement.setInt(2, id);
            statement.executeUpdate();
        }
    }

    String playerIpName(UUID uuid) throws SQLException {
        try (PreparedStatement statement = this.connection.prepareStatement(
                "SELECT name FROM player_ips WHERE uuid = ?")) {
            statement.setString(1, uuid.toString());
            try (ResultSet result = statement.executeQuery()) {
                return result.next() ? result.getString(1) : null;
            }
        }
    }
}
