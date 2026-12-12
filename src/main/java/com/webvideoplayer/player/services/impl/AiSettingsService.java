package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.dto.AiSettingsDtos.ConfigResponse;
import com.webvideoplayer.player.entities.ApplicationSetting;
import com.webvideoplayer.player.repositories.ApplicationSettingRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Optional;

/**
 * Stores the AI assistant's on/off switch and Groq API key in the
 * application settings table.
 *
 * The key is deliberately kept out of the generic settings API
 * (SettingsService only exposes known boolean settings), and it is never
 * returned to the browser. The Settings page is the only source of the
 * key: it is never read from configuration files or environment variables.
 */
@Service
public class AiSettingsService {

    static final String ENABLED_KEY = "ai.assistantEnabled";
    static final String API_KEY_KEY = "ai.groq.apiKey";

    private final ApplicationSettingRepository settingsRepository;

    public AiSettingsService(
            ApplicationSettingRepository settingsRepository
    ) {
        this.settingsRepository = settingsRepository;
    }

    @Transactional(readOnly = true)
    public boolean isEnabled() {
        return settingsRepository.findById(ENABLED_KEY)
                .map(setting -> "true".equalsIgnoreCase(setting.getValue()))
                .orElse(false);
    }

    /** The key saved from the Settings page, if any. */
    @Transactional(readOnly = true)
    public Optional<String> getApiKey() {
        return settingsRepository.findById(API_KEY_KEY)
                .map(ApplicationSetting::getValue)
                .filter(value -> !value.isBlank());
    }

    /** True when the assistant is switched on and has a key. */
    @Transactional(readOnly = true)
    public boolean isActive() {
        return isEnabled() && getApiKey().isPresent();
    }

    @Transactional(readOnly = true)
    public ConfigResponse getConfig() {
        boolean enabled = isEnabled();

        Optional<String> key = getApiKey();

        return new ConfigResponse(
                enabled,
                key.isPresent(),
                key.isPresent() ? "SETTINGS" : "NONE",
                key.map(this::mask).orElse(null),
                enabled && key.isPresent()
        );
    }

    @Transactional
    public void setEnabled(boolean enabled) {
        save(ENABLED_KEY, Boolean.toString(enabled));
    }

    @Transactional
    public void setApiKey(String apiKey) {
        save(API_KEY_KEY, apiKey);
    }

    @Transactional
    public void clearApiKey() {
        settingsRepository.findById(API_KEY_KEY)
                .ifPresent(settingsRepository::delete);
    }

    private void save(String key, String value) {
        ApplicationSetting setting = settingsRepository.findById(key)
                .orElseGet(() -> new ApplicationSetting(key, value));

        setting.setValue(value);
        setting.setUpdatedAt(LocalDateTime.now().toString());
        settingsRepository.save(setting);
    }

    private String mask(String key) {
        String tail = key.length() > 4
                ? key.substring(key.length() - 4)
                : "";

        return "gsk_••••" + tail;
    }
}
