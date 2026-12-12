package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.dto.TmdbDtos.ConfigResponse;
import com.webvideoplayer.player.entities.ApplicationSetting;
import com.webvideoplayer.player.repositories.ApplicationSettingRepository;
import com.webvideoplayer.player.tmdb.TmdbClient;
import com.webvideoplayer.player.tmdb.TmdbException;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Stores the TMDB API key in the application settings table. The
 * Settings page is the only source of the key, and it is never returned
 * to the browser.
 */
@Service
@RequiredArgsConstructor
public class TmdbSettingsService {

    static final String API_KEY_KEY = "tmdb.apiKey";

    // v3 API key (32 hex characters) or v4 read access token (a JWT).
    private static final Pattern KEY_PATTERN = Pattern.compile(
            "[A-Fa-f0-9]{32}|eyJ[A-Za-z0-9_-]{10,600}"
                    + "\\.[A-Za-z0-9_-]{10,1000}\\.[A-Za-z0-9_-]{10,400}"
    );

    private final ApplicationSettingRepository settingsRepository;
    private final TmdbClient tmdbClient;

    @Transactional(readOnly = true)
    public Optional<String> getApiKey() {
        return settingsRepository.findById(API_KEY_KEY)
                .map(ApplicationSetting::getValue)
                .filter(value -> !value.isBlank());
    }

    @Transactional(readOnly = true)
    public ConfigResponse getConfig() {
        Optional<String> key = getApiKey();

        return new ConfigResponse(
                key.isPresent(),
                key.map(this::mask).orElse(null)
        );
    }

    /** Checks the key with TMDB, then saves it. */
    public ConfigResponse saveKey(String rawKey) {
        String key = rawKey == null ? "" : rawKey.trim();

        if (!KEY_PATTERN.matcher(key).matches()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "That doesn't look like a TMDB API key (use the API "
                            + "key or the read access token from your TMDB "
                            + "account settings)"
            );
        }

        try {
            tmdbClient.verifyKey(key);
        } catch (TmdbException e) {
            int status = e.getUpstreamStatus();

            if (status == 401 || status == 403) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "TMDB rejected this API key"
                );
            }

            // An unverified key is not saved: it would only fail later,
            // in the middle of an import.
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Couldn't reach TMDB to check the key. Check your "
                            + "internet connection and try again."
            );
        }

        store(key);

        return getConfig();
    }

    @Transactional
    public ConfigResponse clearKey() {
        settingsRepository.findById(API_KEY_KEY)
                .ifPresent(settingsRepository::delete);

        return getConfig();
    }

    @Transactional
    protected void store(String key) {
        ApplicationSetting setting = settingsRepository.findById(API_KEY_KEY)
                .orElseGet(() -> new ApplicationSetting(API_KEY_KEY, key));

        setting.setValue(key);
        setting.setUpdatedAt(LocalDateTime.now().toString());
        settingsRepository.save(setting);
    }

    private String mask(String key) {
        String tail = key.length() > 4
                ? key.substring(key.length() - 4)
                : "";

        return "••••" + tail;
    }
}
