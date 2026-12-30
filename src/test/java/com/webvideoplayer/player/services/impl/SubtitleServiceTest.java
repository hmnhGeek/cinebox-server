package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.entities.Collection;
import com.webvideoplayer.player.entities.MediaItem;
import com.webvideoplayer.player.repositories.MediaItemRepository;
import com.webvideoplayer.player.utils.FfmpegExecutables;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SubtitleServiceTest {

    private static final String SRT = "1\r\n00:00:01,000 --> 00:00:02,500\r\nCafé <i>noir</i>\r\n\r\n";

    private final MediaItemRepository items = mock(MediaItemRepository.class);
    private final AtomicInteger conversions = new AtomicInteger();
    private final SubtitleService service = new SubtitleService(items, (text, format) -> {
        conversions.incrementAndGet();
        return text;
    });

    private void video(Path root, String relativePath) throws IOException {
        Files.createDirectories(root.resolve(relativePath).getParent());
        Files.writeString(root.resolve(relativePath), "video");
        Collection collection = mock(Collection.class);
        when(collection.getFolder()).thenReturn(root.toString());
        MediaItem item = mock(MediaItem.class);
        when(item.getCollection()).thenReturn(collection);
        when(item.getRelativePath()).thenReturn(relativePath);
        when(items.findWithCollection("m1")).thenReturn(Optional.of(item));
    }

    private static void write(Path file, String text) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, text);
    }

    private List<String> labels() {
        return service.tracks("m1").stream().map(SubtitleService.Track::label).toList();
    }

    @Test
    void aMovieFolderOfOneFilmOffersEverySubtitleThere(@TempDir Path root) throws IOException {
        video(root, "Heat/Heat.mkv");
        write(root.resolve("Heat/preview.mp4"), "preview");
        write(root.resolve("Heat/Heat.srt"), SRT);
        write(root.resolve("Heat/Heat.en.forced.srt"), SRT);
        write(root.resolve("Heat/Heat.en.hi.srt"), SRT);
        write(root.resolve("Heat/Heat.hi.vtt"), "WEBVTT");
        write(root.resolve("Heat/Subs/2_French.ass"), "x");
        write(root.resolve("Heat/._Heat.srt"), SRT);
        write(root.resolve("Heat/notes.txt"), "no");

        assertEquals(List.of("English · SDH", "French", "Hindi", "Subtitles (SRT)", "English · Forced"),
                labels());
    }

    @Test
    void amongSeveralVideosOnlyTheNamedOnesBelong(@TempDir Path root) throws IOException {
        video(root, "Trip/beach.mp4");
        write(root.resolve("Trip/hills.mp4"), "video");
        write(root.resolve("Trip/beach.en.srt"), SRT);
        write(root.resolve("Trip/hills.srt"), SRT);
        write(root.resolve("Trip/beachside.srt"), SRT);
        write(root.resolve("Trip/Subtitles/beach.de.srt"), SRT);

        assertEquals(List.of("English", "German"), labels());
    }

    @Test
    void aVideoLooseInTheCollectionTakesOnlyItsOwn(@TempDir Path root) throws IOException {
        video(root, "clip.mp4");
        write(root.resolve("clip.srt"), SRT);
        write(root.resolve("other.srt"), SRT);

        assertEquals(1, service.tracks("m1").size());
    }

    @Test
    void anOlderFileIsReadAndNothingOnDiskChanges(@TempDir Path root) throws IOException {
        video(root, "Heat/Heat.mkv");
        byte[] latin = SRT.getBytes(Charset.forName("windows-1252"));
        Files.write(root.resolve("Heat/Heat.srt"), latin);
        List<String> before = names(root);
        String id = service.tracks("m1").getFirst().id();

        String text = new String(service.webVtt("m1", id), StandardCharsets.UTF_8);
        service.webVtt("m1", id);

        assertTrue(text.contains("Café"), text);
        assertEquals(1, conversions.get());
        assertEquals(before, names(root));
        org.junit.jupiter.api.Assertions.assertArrayEquals(latin, Files.readAllBytes(root.resolve("Heat/Heat.srt")));
    }

    @Test
    void anUnknownTrackOrAPathIsNotFound(@TempDir Path root) throws IOException {
        video(root, "Heat/Heat.mkv");
        write(root.resolve("Heat/Heat.srt"), SRT);

        assertThrows(ResponseStatusException.class, () -> service.webVtt("m1", "Heat.srt"));
        assertThrows(ResponseStatusException.class, () -> service.webVtt("m1", "../Heat.srt"));
    }

    @Test
    void anAddedFileSitsBesideTheVideoAndReplacesNothing(@TempDir Path root) throws IOException {
        video(root, "Heat/Heat.mkv");
        write(root.resolve("Heat/Heat.en.srt"), "mine");
        byte[] added = SRT.getBytes(StandardCharsets.UTF_8);

        assertEquals("English (2)", service.add("m1", "download.srt", added, "en").label());
        assertEquals("English (3)", service.add("m1", "download.srt", added, "en").label());

        assertEquals("mine", Files.readString(root.resolve("Heat/Heat.en.srt")));
        org.junit.jupiter.api.Assertions.assertArrayEquals(added,
                Files.readAllBytes(root.resolve("Heat/Heat.en.2.srt")));
        assertEquals("video", Files.readString(root.resolve("Heat/Heat.mkv")));
    }

    @Test
    void whatIsNotASubtitleIsRefusedAndNothingIsSaved(@TempDir Path root) throws IOException {
        video(root, "Heat/Heat.mkv");
        List<String> before = names(root);
        byte[] text = "hello".getBytes(StandardCharsets.UTF_8);
        byte[] good = SRT.getBytes(StandardCharsets.UTF_8);

        assertThrows(ResponseStatusException.class, () -> service.add("m1", "a.srt", text, null));
        assertThrows(ResponseStatusException.class, () -> service.add("m1", "a.exe", good, null));
        assertThrows(ResponseStatusException.class, () -> service.add("m1", "a.srt", new byte[0], null));
        assertThrows(ResponseStatusException.class, () -> service.add("m1", "a.srt", good, "../x"));
        assertEquals(before, names(root));
    }

    @Test
    void ffmpegTurnsSubRipIntoWebVtt() throws Exception {
        assumeTrue(available(), "FFmpeg is not installed here");

        String text = new String(SubtitleService.ffmpeg(SRT.getBytes(StandardCharsets.UTF_8), "srt"),
                StandardCharsets.UTF_8);

        assertTrue(text.startsWith("WEBVTT"), text);
        assertTrue(text.contains("00:01.000 --> 00:02.500"), text);
        assertTrue(text.contains("Café"), text);
    }

    private static boolean available() {
        try {
            return new ProcessBuilder(FfmpegExecutables.ffmpeg(), "-version")
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD).start().waitFor() == 0;
        } catch (IOException e) {
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static List<String> names(Path root) throws IOException {
        try (Stream<Path> paths = Files.walk(root)) {
            return paths.map(path -> root.relativize(path).toString()).sorted().toList();
        }
    }
}
