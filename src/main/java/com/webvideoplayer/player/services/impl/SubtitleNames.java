package com.webvideoplayer.player.services.impl;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** Reads a subtitle's language and kind from its file name, such as "Film.en.forced.srt". */
final class SubtitleNames {

    /* Two-letter code by every way a file name writes a language: en, eng, english. */
    private static final Map<String, String> LANGUAGES = new HashMap<>();

    static {
        for (String code : Locale.getISOLanguages()) {
            Locale language = Locale.of(code);
            LANGUAGES.put(code, code);
            LANGUAGES.put(language.getDisplayLanguage(Locale.ENGLISH).toLowerCase(Locale.ROOT), code);
            try {
                LANGUAGES.put(language.getISO3Language(), code);
            } catch (java.util.MissingResourceException ignored) {
                // No three-letter code for this one.
            }
        }
        // The older three-letter codes that subtitle sites use.
        Map.of("fre", "fr", "ger", "de", "chi", "zh", "cze", "cs", "dut", "nl", "gre", "el",
                "per", "fa", "rum", "ro", "slo", "sk", "ice", "is").forEach(LANGUAGES::put);
    }

    private SubtitleNames() {
    }

    /** {@code described} is what the file name says beyond the video's own name. */
    static SubtitleService.Track describe(String id, String described, String extension) {
        String language = null;
        boolean forced = false;
        boolean hearing = false;
        String[] words = described.toLowerCase(Locale.ROOT).split("[^\\p{L}]+");
        // From the end: the language is written last, and a title may hold words like "it".
        for (int i = words.length - 1; i >= 0; i--) {
            String word = words[i];
            if (word.isEmpty()) {
                continue;
            }
            if (word.equals("forced")) {
                forced = true;
            } else if (word.equals("sdh") || word.equals("cc") || word.equals("hi") && language != null) {
                hearing = true;
            } else if (language == null) {
                language = LANGUAGES.get(word);
                if (language == null) {
                    break;
                }
            }
        }
        // "Film.en.hi.srt" is English for the hard of hearing, not Hindi.
        if ("hi".equals(language)) {
            for (String word : words) {
                String other = LANGUAGES.get(word);
                if (other != null && !other.equals("hi")) {
                    language = other;
                    hearing = true;
                    break;
                }
            }
        }
        String name = language == null
                ? plain(described, extension)
                : Locale.of(language).getDisplayLanguage(Locale.ENGLISH);
        String label = name + (hearing ? " · SDH" : "") + (forced ? " · Forced" : "");
        return new SubtitleService.Track(id, label, language, forced);
    }

    private static String plain(String described, String extension) {
        String text = described.replaceAll("^[\\s._-]+|[\\s._-]+$", "");
        return text.isEmpty() ? "Subtitles (" + extension.toUpperCase(Locale.ROOT) + ")" : text;
    }
}
