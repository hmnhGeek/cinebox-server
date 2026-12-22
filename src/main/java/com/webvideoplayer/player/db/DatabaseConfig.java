package com.webvideoplayer.player.db;

import com.zaxxer.hikari.HikariDataSource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import javax.sql.DataSource;
import java.io.IOException;
import java.nio.file.Path;

/**
 * Builds the application DataSource. The database is encrypted
 * (SQLCipher, AES-256) unless {@code cinebox.database.encryption=off}, which is
 * meant only for development.
 */
@Slf4j
@Configuration
public class DatabaseConfig {

    @Bean(destroyMethod = "close")
    public DataSource dataSource(
            @Value("${cinebox.database.path:./data/cinebox.db}") Path configuredPath,
            @Value("${cinebox.database.key-file:}") String keyFileSetting,
            @Value("${cinebox.database.encryption:on}") String encryption)
            throws IOException {

        Path db = configuredPath.toAbsolutePath().normalize();
        boolean encrypted = !"off".equalsIgnoreCase(encryption.trim());
        DatabaseEncryption.State state = DatabaseEncryption.detect(db);

        HikariDataSource ds = new HikariDataSource();
        ds.setDriverClassName("org.sqlite.JDBC");
        ds.setPoolName("cinebox-db");
        // With a write-ahead log, reading never waits for writing. Without it one slow request
        // and one write together turn every other request away, sign-in checks included.
        ds.addDataSourceProperty("journal_mode", "WAL");
        // A write waits its turn rather than failing at once.
        ds.addDataSourceProperty("busy_timeout", "10000");

        if (!encrypted) {
            if (state == DatabaseEncryption.State.ENCRYPTED) {
                throw new IllegalStateException("The database is encrypted but "
                        + "cinebox.database.encryption is off.");
            }
            log.warn("Database encryption is OFF (development mode).");
            ds.setJdbcUrl("jdbc:sqlite:" + db.toString().replace('\\', '/'));
            return ds;
        }

        Path keyFile = keyFileSetting.isBlank()
                ? DatabaseKeyStore.defaultKeyFile()
                : Path.of(keyFileSetting).toAbsolutePath().normalize();

        // A new key may only be made when no encrypted database depends on it.
        String key = DatabaseKeyStore.load(
                keyFile, state != DatabaseEncryption.State.ENCRYPTED);

        switch (state) {
            case PLAIN -> {
                log.warn("Encrypting the existing database (one time). "
                        + "The original file is kept, renamed, and is not modified.");
                Path backup = DatabaseEncryption.convertPlainToEncrypted(db, key);
                log.warn("Database encrypted. UNENCRYPTED original kept at: {} "
                        + "- delete it once you have confirmed the app works.", backup);
            }
            case ENCRYPTED -> DatabaseEncryption.verifyKey(db, key);
            case MISSING -> DatabaseEncryption.createEmpty(db, key);
        }

        log.info("Database encryption: ON (key file: {})", keyFile);
        // The key goes in as a connection property, never in the URL: the URL
        // is logged at startup and shown by tools.
        ds.setJdbcUrl(DatabaseEncryption.keylessEncryptedUrl(db));
        ds.addDataSourceProperty("key", key);
        return ds;
    }
}
