package com.webvideoplayer.player.db;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/** Boots the whole app on a throwaway encrypted database (never the real one). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class EncryptedDatabaseBootTest {

    private static final Path DIR;

    static {
        try {
            DIR = Files.createTempDirectory("cinebox-enc-boot");
        } catch (Exception ex) {
            throw new ExceptionInInitializerError(ex);
        }
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("cinebox.database.path", () -> DIR.resolve("test.db").toString());
        r.add("cinebox.database.key-file", () -> DIR.resolve("db.key").toString());
        r.add("cinebox.database.encryption", () -> "on");
        r.add("cinebox.person-profiles.storage.root", () -> DIR.resolve("profiles").toString());
        r.add("cinebox.person-profiles.storage.key-file", () -> DIR.resolve("img.key").toString());
    }

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void appRunsOnEncryptedDatabase() throws Exception {
        Integer tables = jdbc.queryForObject(
                "select count(*) from sqlite_master where type='table'", Integer.class);
        assertNotNull(tables);
        assertTrue(tables > 0, "Hibernate should have created the schema");

        byte[] raw = Files.readAllBytes(DIR.resolve("test.db"));
        String text = new String(raw, StandardCharsets.ISO_8859_1);
        assertFalse(text.startsWith("SQLite format 3"));
        assertFalse(text.contains("person_profile"));
        assertTrue(Files.exists(DIR.resolve("db.key")));

        // The key must never appear in the JDBC URL, which gets logged.
        String key = Files.readString(DIR.resolve("db.key")).trim();
        String url = jdbc.getDataSource().getConnection().getMetaData().getURL();
        assertFalse(url.contains(key), "key leaked into JDBC URL");
        assertFalse(url.contains("key="), "key parameter in JDBC URL");
    }
}
