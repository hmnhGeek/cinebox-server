package com.webvideoplayer.player.services.impl;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ExploreTaglineTest {

    @Test
    void takesTheFirstSentence() {
        assertEquals("Mara Ellison is an actor born by the sea.",
                ExploreService.tagline("Mara Ellison is an actor\nborn by the sea. More follows."));
        assertEquals("Dr. Theo Vantreight turned to acting late.",
                ExploreService.tagline("Dr. Theo Vantreight turned to acting late. Then more."));
    }

    @Test
    void copesWithShortLongAndMissingText() {
        assertNull(ExploreService.tagline(null));
        assertNull(ExploreService.tagline("  "));
        assertEquals("An actor", ExploreService.tagline(" An actor "));
        assertEquals(223, ExploreService.tagline("a".repeat(500)).length());
    }
}
