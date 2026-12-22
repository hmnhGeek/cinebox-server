package com.webvideoplayer.player.db;

import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Every request reads the database to see who is asking, so a read must never be refused because
 * something else is being read slowly while a third thing waits to be written.
 */
class DatabaseLockTest {

    @TempDir
    Path dir;

    @Test
    void readsGoOnWhileASlowReadAndAWriteOverlap() throws Exception {
        try (HikariDataSource database = (HikariDataSource) new DatabaseConfig()
                .dataSource(dir.resolve("locks.db"), dir.resolve("locks.key").toString(), "on")) {
            try (Connection setup = database.getConnection(); Statement s = setup.createStatement()) {
                s.execute("CREATE TABLE item (name TEXT)");
            }
            try (Connection slow = database.getConnection();
                 Connection writer = database.getConnection();
                 Connection request = database.getConnection()) {
                // A request still going through a folder, inside its transaction.
                slow.setAutoCommit(false);
                assertEquals(0, count(slow));

                CompletableFuture<Void> write = CompletableFuture.runAsync(() -> {
                    try (Statement s = writer.createStatement()) {
                        s.execute("INSERT INTO item VALUES ('label')");
                    } catch (SQLException ex) {
                        throw new IllegalStateException(ex);
                    }
                });
                Thread.sleep(500);

                try (Statement s = request.createStatement()) {
                    s.execute("PRAGMA busy_timeout=500");
                }
                assertDoesNotThrow(() -> count(request), "a sign-in check was refused");

                slow.commit();
                assertDoesNotThrow(() -> write.join(), "the write was refused");
            }
        }
    }

    private static int count(Connection connection) throws SQLException {
        try (Statement s = connection.createStatement();
             ResultSet result = s.executeQuery("SELECT count(*) FROM item")) {
            result.next();
            return result.getInt(1);
        }
    }
}
