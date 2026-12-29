package com.webvideoplayer.player.backup;

import com.webvideoplayer.player.repositories.ApplicationSettingRepository;
import com.webvideoplayer.player.auth.UserSessionRepository;
import com.webvideoplayer.player.db.WriteTurns;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Environment;

import javax.sql.DataSource;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

@Configuration
public class BackupConfig {

    private final Environment environment;
    private final UserSessionRepository sessions;

    private final ApplicationSettingRepository settings;

    public BackupConfig(Environment environment, UserSessionRepository sessions,
                        ApplicationSettingRepository settings) {
        this.environment = environment;
        this.settings = settings;
        this.sessions = sessions;
    }

    @Bean
    BackupService backupService(DataSource dataSource, WriteTurns turns,
            @Value("${cinebox.version:0.0.0}") String version) {
        return new BackupService(BackupLayout.from(environment), dataSource, turns, version);
    }

    /* The restored data carries the sign-ins of its day; everyone signs in again. */
    @EventListener(ApplicationReadyEvent.class)
    void afterRestore() throws IOException {
        Path restored = BackupLayout.from(environment).dataFolder().resolve(RestoreApplier.RESTORED);
        if (Files.isRegularFile(restored)) {
            sessions.deleteAll();
            // Restored provider code runs only once it has been looked at again.
            settings.findAll().stream()
                    .filter(s -> s.getKey().startsWith("provider.") && s.getKey().endsWith(".approved"))
                    .toList()
                    .forEach(settings::delete);
            Files.delete(restored);
        }
    }
}
