package me.simpmc.simpmcpunish.database;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/**
 * Minimal seam over the JDBC connection pool and the dedicated database
 * executor.
 *
 * <p>Production code uses {@link DatabaseManager}. Tests can provide an
 * in-memory implementation (for example a single pinned SQLite connection whose
 * work runs inline) so DAO behaviour is testable without a server or a real
 * database.</p>
 */
public interface ConnectionSource {
    /** Borrows a connection. The caller owns it and must close it. */
    Connection getConnection() throws SQLException;

    /** Runs blocking JDBC work on the database executor. */
    <T> CompletableFuture<T> supplyAsync(Supplier<T> work);

    /** Runs a blocking JDBC action on the database executor. */
    CompletableFuture<Void> runAsync(Runnable work);
}