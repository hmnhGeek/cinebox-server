package com.webvideoplayer.player.utils;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Reading a video's length gives up on a program that never answers. */
class VideoDurationLimitTest {

    private static final String JAVA = Path.of(System.getProperty("java.home"), "bin", "java").toString();

    @TempDir
    Path dir;

    private List<String> program(String body) throws IOException {
        Path source = dir.resolve("Probe.java");
        Files.writeString(source, "public class Probe { public static void main(String[] a) throws Exception { "
                + body + " } }");
        return List.of(JAVA, source.toString());
    }

    @Test
    void stopsAProgramThatNeverAnswers() throws Exception {
        List<String> stuck = program("Thread.sleep(600_000);");
        long started = System.nanoTime();

        IOException failure = assertThrows(IOException.class,
                () -> VideoDurationUtils.run(stuck, Duration.ofSeconds(3), dir.resolve("film.mp4")));

        assertTrue(failure.getMessage().contains("took too long"), failure.getMessage());
        assertTrue(Duration.ofNanos(System.nanoTime() - started).toSeconds() < 20);
    }

    @Test
    void returnsWhatIsPrinted() throws Exception {
        assertEquals("12.5", VideoDurationUtils.run(program("System.out.println(12.5);"),
                Duration.ofSeconds(60), dir.resolve("film.mp4")));
    }
}
