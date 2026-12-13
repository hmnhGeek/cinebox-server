package com.webvideoplayer.player.services.impl;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * Encrypts any person profile images that were stored as plain files before
 * encryption existed. Never touches the database: stored paths stay valid.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ProfileImageMigrationRunner implements ApplicationRunner {

    private final PersonProfileStorageService storageService;

    @Override
    public void run(ApplicationArguments args) {
        try {
            int migrated = storageService.migrateAllLegacy();
            if (migrated > 0) {
                log.info("Encrypted {} existing person profile image(s).", migrated);
            }
        } catch (RuntimeException exception) {
            // Storage may be unavailable; images are also migrated on first read.
            log.warn("Profile image encryption migration skipped: {}",
                    exception.getMessage());
        }
    }
}
