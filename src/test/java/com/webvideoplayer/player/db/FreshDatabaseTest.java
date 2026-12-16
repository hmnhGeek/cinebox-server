package com.webvideoplayer.player.db;

import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * A new install has no database file when the connection pool starts. Every
 * pooled connection must see the schema that the first one creates, without
 * the app being restarted.
 */
class FreshDatabaseTest {

    @TempDir
    Path temp;

    @Test
    void connectionsOpenedBeforeTheSchemaExistsCanUseIt() throws Exception {
        HikariDataSource ds = (HikariDataSource) new DatabaseConfig().dataSource(
                temp.resolve("fresh.db"), temp.resolve("db.key").toString(), "on");
        try (ds;
             Connection first = ds.getConnection();
             Connection second = ds.getConnection();
             Connection third = ds.getConnection()) {

            // Each one touches the database while it is still empty.
            for (Connection c : new Connection[]{first, second, third}) {
                try (Statement s = c.createStatement();
                     ResultSet r = s.executeQuery("select count(*) from sqlite_master")) {
                    r.next();
                }
            }

            try (Statement s = first.createStatement()) {
                s.execute("create table collections(id text primary key)");
                s.execute("insert into collections values('one')");
            }

            for (Connection c : new Connection[]{second, third}) {
                try (Statement s = c.createStatement();
                     ResultSet r = s.executeQuery("select count(*) from collections")) {
                    r.next();
                    assertEquals(1, r.getInt(1));
                }
            }

            try (Statement s = second.createStatement()) {
                s.execute("insert into collections values('two')");
            }
            try (Statement s = third.createStatement();
                 ResultSet r = s.executeQuery("select count(*) from collections")) {
                r.next();
                assertEquals(2, r.getInt(1));
            }
        }
    }
}
