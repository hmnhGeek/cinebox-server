package com.webvideoplayer.player.photos;

import java.util.List;

/**
 * What the user asked about their photos, as understood by the language model. It holds only words
 * from the user's own message; the matching against photo names happens on this computer.
 *
 * @param terms     words that may be in an album or folder name; empty means nothing in particular
 * @param slideshow whether to play it
 * @param surprise  whether CineBox should choose
 * @param count     whether the user asked how many there are
 * @param music     a slideshow track id, "off", or empty for the saved choice
 * @param seconds   seconds per photo, or null for the saved choice
 * @param reply     the model's short lead-in sentence; written without sight of any photo
 */
public record PhotoAsk(
        List<String> terms,
        boolean slideshow,
        boolean surprise,
        boolean count,
        String music,
        Integer seconds,
        String reply
) {

    public static final int MAX_TERMS = 5;
}
