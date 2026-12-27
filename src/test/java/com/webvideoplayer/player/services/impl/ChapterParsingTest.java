package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.services.impl.FFprobeService.Chapter;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ChapterParsingTest {

    private static List<Chapter> parse(String json) {
        return FFprobeService.parseChapters(new ObjectMapper().readTree(json));
    }

    @Test
    void readsStartsAndNamesTheUntitled() {
        assertEquals(List.of(new Chapter(0, "Opening"), new Chapter(62.5, "Chapter 2")), parse("""
                {"chapters":[{"start_time":"0.000000","tags":{"title":" Opening "}},
                             {"start_time":"62.500000"},
                             {"start_time":"N/A"}]}"""));
    }

    @Test
    void aSingleChapterCountsAsNone() {
        assertEquals(List.of(), parse("{\"chapters\":[{\"start_time\":\"0\"}]}"));
        assertEquals(List.of(), parse("{}"));
    }
}
