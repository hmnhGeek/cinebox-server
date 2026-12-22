package com.webvideoplayer.player.photos;

import com.webvideoplayer.player.auth.CurrentUser;
import com.webvideoplayer.player.auth.UserSetting;
import com.webvideoplayer.player.auth.UserSettingRepository;
import com.webvideoplayer.player.entities.ApplicationSetting;
import com.webvideoplayer.player.photos.PhotoDtos.PhotoSettingsDTO;
import com.webvideoplayer.player.repositories.ApplicationSettingRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Photo preferences (slideshow and grid choices, and whether Photos shows on the home page).
 * They are stored as extra rows in the existing application settings table, so no table or
 * column is added; the general settings service ignores keys it does not know.
 */
@Service
@RequiredArgsConstructor
public class PhotoSettingsService {

    static final String SECONDS = "photos.slideshowSeconds";
    static final String MUSIC = "photos.slideshowMusic";
    static final String VOLUME = "photos.slideshowVolume";
    static final String DENSITY = "photos.density";
    static final String SHOW_ON_HOME = "photos.showOnHome";

    static final Set<Integer> SECONDS_CHOICES = Set.of(3, 5, 8);
    static final Set<String> MUSIC_CHOICES = Set.of(
            "off", "soft-dawn", "velvet-evening", "moonlit-piano", "storm-rising", "golden-hour",
            "rainy-window", "ocean-drift", "candlelight", "first-dance", "sunday-stroll",
            "picnic", "old-cinema", "music-box", "starfield", "snowfall", "midnight-lounge", "silk",
            "lemonade", "confetti");
    static final Set<String> DENSITY_CHOICES = Set.of("small", "medium", "large");

    private final ApplicationSettingRepository settings;
    private final UserSettingRepository userSettings;
    private final CurrentUser currentUser;

    @Transactional(readOnly = true)
    public PhotoSettingsDTO get() {
        return new PhotoSettingsDTO(
                intValue(SECONDS, 5),
                stringValue(MUSIC, "soft-dawn"),
                intValue(VOLUME, 60),
                stringValue(DENSITY, "medium"),
                !"false".equalsIgnoreCase(stringValue(SHOW_ON_HOME, "true")));
    }

    @Transactional
    public PhotoSettingsDTO update(PhotoSettingsDTO request) {
        if (request == null) {
            throw bad("Settings request cannot be empty.");
        }
        List<UserSetting> changed = new ArrayList<>();

        if (request.slideshowSeconds() != null) {
            if (!SECONDS_CHOICES.contains(request.slideshowSeconds())) {
                throw bad("Seconds per photo must be 3, 5 or 8.");
            }
            changed.add(upsert(SECONDS, String.valueOf(request.slideshowSeconds())));
        }
        if (request.slideshowMusic() != null) {
            if (!MUSIC_CHOICES.contains(request.slideshowMusic())) {
                throw bad("Unknown music choice.");
            }
            changed.add(upsert(MUSIC, request.slideshowMusic()));
        }
        if (request.slideshowVolume() != null) {
            if (request.slideshowVolume() < 0 || request.slideshowVolume() > 100) {
                throw bad("Volume must be between 0 and 100.");
            }
            changed.add(upsert(VOLUME, String.valueOf(request.slideshowVolume())));
        }
        if (request.density() != null) {
            if (!DENSITY_CHOICES.contains(request.density())) {
                throw bad("Photo size must be small, medium or large.");
            }
            changed.add(upsert(DENSITY, request.density()));
        }
        if (request.showOnHome() != null) {
            changed.add(upsert(SHOW_ON_HOME, String.valueOf(request.showOnHome())));
        }

        userSettings.saveAll(changed);
        return get();
    }

    /** Every photo setting is how one person likes to look at photos. */
    private UserSetting upsert(String key, String value) {
        String userId = currentUser.id();
        UserSetting row = userSettings.findByUserIdAndKey(userId, key)
                .orElseGet(() -> new UserSetting(userId, key, value));
        row.setValue(value);
        return row;
    }

    /** The person's own choice, else what was saved before there were accounts. */
    private String stringValue(String key, String fallback) {
        return userSettings.findByUserIdAndKey(currentUser.id(), key).map(UserSetting::getValue)
                .or(() -> settings.findById(key).map(ApplicationSetting::getValue))
                .orElse(fallback);
    }

    private int intValue(String key, int fallback) {
        try {
            return Integer.parseInt(stringValue(key, String.valueOf(fallback)));
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    private static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
