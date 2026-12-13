package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.dto.ApplicationSettingsDTO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Reads the preview choices from the saved application settings. */
@Component
@RequiredArgsConstructor
public class SettingsPreviewPreferences implements PreviewPreferences {

    private final SettingsService settingsService;

    @Override
    public boolean autoCreateAfterSync() {
        return previews().autoCreateAfterSync();
    }

    @Override
    public boolean fasterCreation() {
        return previews().fasterCreation();
    }

    private ApplicationSettingsDTO.PreviewSettings previews() {
        return settingsService.getSettings().previews();
    }
}
