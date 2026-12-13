package com.webvideoplayer.player.utils;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VideoPreviewUtilsTest {

    @Test
    void unknownDurationHasNoPlan() {
        assertTrue(VideoPreviewUtils.planTimestamps(0).isEmpty());
        assertTrue(VideoPreviewUtils.planTimestamps(-5).isEmpty());
        assertTrue(VideoPreviewUtils.planTimestamps(Double.NaN).isEmpty());
    }

    @Test
    void veryShortVideoGetsOneClipFromTheStart() {
        assertEquals(List.of(0.0), VideoPreviewUtils.planTimestamps(6));
    }

    @Test
    void clipsNeverOverlapEvenForShortVideos() {
        for (double duration = 4; duration <= 400; duration += 1.5) {
            List<Double> times = VideoPreviewUtils.planTimestamps(duration);

            assertFalse(times.isEmpty(), "duration " + duration);

            for (int i = 1; i < times.size(); i++) {
                assertTrue(
                        times.get(i) - times.get(i - 1)
                                >= VideoPreviewUtils.SEGMENT_SECONDS - 1e-9,
                        "clips overlap for duration " + duration
                );
            }
        }
    }

    @Test
    void clipCountGrowsWithLengthButIsCapped() {
        assertEquals(3, VideoPreviewUtils.planTimestamps(600).size());
        assertEquals(8, VideoPreviewUtils.planTimestamps(3 * 3600).size());
        assertEquals(8, VideoPreviewUtils.planTimestamps(20 * 3600).size());
    }

    @Test
    void clipsStayInsideTheVideoAndIncrease() {
        double duration = 7200;
        List<Double> times = VideoPreviewUtils.planTimestamps(duration);

        for (int i = 0; i < times.size(); i++) {
            assertTrue(times.get(i) >= 0);
            assertTrue(times.get(i) + VideoPreviewUtils.SEGMENT_SECONDS
                    <= duration);

            if (i > 0) {
                assertTrue(times.get(i) > times.get(i - 1));
            }
        }
    }

    @Test
    void commandSeeksEachClipOnItsOwnInputInsteadOfDecodingTheFilm() {
        List<Double> times = List.of(10.0, 500.5, 1000.0);

        List<String> command = VideoPreviewUtils.buildCommand(
                "ffmpeg",
                Path.of("movie.mkv"),
                times,
                Path.of("out", "preview.mp4.part"),
                2
        );

        long inputs = command.stream().filter("-i"::equals).count();
        long seeks = command.stream().filter("-ss"::equals).count();

        assertEquals(3, inputs);
        assertEquals(3, seeks);
        assertTrue(command.contains("500.500"));

        String filter = command.get(command.indexOf("-filter_complex") + 1);

        assertFalse(filter.contains("trim"));
        assertTrue(filter.contains("concat=n=3:v=1:a=0[outv]"));
        assertTrue(command.contains("-nostdin"));
        assertTrue(command.contains("libx264"));
    }

    @Test
    void commandWritesOnlyToTheGivenTemporaryFileAsMp4() {
        Path output = Path.of("out", "preview.mp4.part");

        List<String> command = VideoPreviewUtils.buildCommand(
                "ffmpeg",
                Path.of("movie.mkv"),
                List.of(0.0),
                output,
                0
        );

        assertEquals(output.toString(), command.get(command.size() - 1));
        assertEquals("mp4", command.get(command.indexOf("-f") + 1));
        assertFalse(command.contains("-threads"));
    }

    @Test
    void progressIsParsedAndBounded() {
        long total = 9_000_000L;

        assertEquals(50,
                VideoPreviewUtils.parseProgress("out_time_us=4500000", total));
        assertEquals(99,
                VideoPreviewUtils.parseProgress("out_time_us=99000000", total));
        assertEquals(0,
                VideoPreviewUtils.parseProgress("out_time_us=-5", total));
        assertEquals(-1,
                VideoPreviewUtils.parseProgress("frame=10", total));
        assertEquals(-1,
                VideoPreviewUtils.parseProgress("out_time_us=abc", total));
    }
}
