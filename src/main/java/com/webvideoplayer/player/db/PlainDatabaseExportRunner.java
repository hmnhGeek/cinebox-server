package com.webvideoplayer.player.db;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.nio.file.Path;

/**
 * Developer tool: when {@code cinebox.database.export-plain-to} names a file, a
 * plain (UNENCRYPTED) snapshot of the database is written there at startup.
 * The live encrypted database is not changed. Delete the copy after use.
 */
@Slf4j
@Component
public class PlainDatabaseExportRunner implements ApplicationRunner {

    private final Path db;
    private final String keyFileSetting;
    private final String target;
    private final String encryption;

    public PlainDatabaseExportRunner(
            @Value("${cinebox.database.path:./data/cinebox.db}") Path db,
            @Value("${cinebox.database.key-file:}") String keyFileSetting,
            @Value("${cinebox.database.export-plain-to:}") String target,
            @Value("${cinebox.database.encryption:on}") String encryption) {
        this.db = db;
        this.keyFileSetting = keyFileSetting;
        this.target = target;
        this.encryption = encryption;
    }

    @Override
    public void run(ApplicationArguments args) throws Exception {
        if (target == null || target.isBlank()
                || "off".equalsIgnoreCase(encryption.trim())) {
            return;
        }
        Path keyFile = keyFileSetting.isBlank()
                ? DatabaseKeyStore.defaultKeyFile()
                : Path.of(keyFileSetting).toAbsolutePath().normalize();
        String key = DatabaseKeyStore.load(keyFile, false);

        Path out = Path.of(target).toAbsolutePath().normalize();
        DatabaseEncryption.exportPlainCopy(
                db.toAbsolutePath().normalize(), key, out);
        log.warn("Wrote an UNENCRYPTED copy of the database to {} - "
                + "delete it when you are done.", out);
    }
}
