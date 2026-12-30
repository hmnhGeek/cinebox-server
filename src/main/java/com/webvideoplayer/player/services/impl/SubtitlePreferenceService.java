package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.auth.CurrentUser;
import com.webvideoplayer.player.auth.UserSetting;
import com.webvideoplayer.player.auth.UserSettingRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import java.util.Set;

/** How each person likes subtitles, kept with their other choices. */
@Service
@RequiredArgsConstructor
public class SubtitlePreferenceService {

    static final String KEY = "subtitles.preferences";
    private static final Set<String> SIZES = Set.of("small", "medium", "large");

    public record Preferences(boolean enabled, String language, String size, boolean background) {
    }

    private static final Preferences DEFAULTS = new Preferences(false, null, "medium", true);

    private final UserSettingRepository settings;
    private final CurrentUser currentUser;
    private final ObjectMapper json;

    @Transactional(readOnly = true)
    public Preferences get() {
        return settings.findByUserIdAndKey(currentUser.id(), KEY)
                .map(row -> json.readValue(row.getValue(), Preferences.class))
                .orElse(DEFAULTS);
    }

    @Transactional
    public Preferences save(Preferences wanted) {
        if (wanted == null || wanted.size() == null || !SIZES.contains(wanted.size())
                || wanted.language() != null && !wanted.language().matches("[a-z]{2,3}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Those subtitle choices aren't valid.");
        }
        String userId = currentUser.id();
        UserSetting row = settings.findByUserIdAndKey(userId, KEY)
                .orElseGet(() -> new UserSetting(userId, KEY, null));
        row.setValue(json.writeValueAsString(wanted));
        settings.save(row);
        return wanted;
    }
}
