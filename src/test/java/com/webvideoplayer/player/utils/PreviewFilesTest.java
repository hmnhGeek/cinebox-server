package com.webvideoplayer.player.utils;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PreviewFilesTest {

    @Test
    void emptyFolderHasNoPreview(@TempDir Path folder) {
        assertFalse(PreviewFiles.hasUsablePreview(folder));
    }

    @Test
    void missingFolderHasNoPreview(@TempDir Path folder) {
        assertFalse(PreviewFiles.hasUsablePreview(folder.resolve("nope")));
    }

    @Test
    void nonEmptyPreviewCounts(@TempDir Path folder) throws Exception {
        Files.write(folder.resolve("preview.mp4"), new byte[]{1, 2, 3});

        assertTrue(PreviewFiles.hasUsablePreview(folder));
    }

    @Test
    void otherExtensionsAndCaseCountLikeTheServingEndpoint(
            @TempDir Path folder
    ) throws Exception {
        Files.write(folder.resolve("Preview.WEBM"), new byte[]{1});

        assertTrue(PreviewFiles.hasUsablePreview(folder));
    }

    @Test
    void emptyPreviewFromAnEarlierFailedRunDoesNotCount(
            @TempDir Path folder
    ) throws Exception {
        Files.createFile(folder.resolve("preview.mp4"));

        assertFalse(PreviewFiles.hasUsablePreview(folder));
    }

    @Test
    void unfinishedTempFileNeverCountsAndIsNeverServed(
            @TempDir Path folder
    ) throws Exception {
        Files.write(folder.resolve(PreviewFiles.TEMP_NAME), new byte[]{1, 2});

        assertFalse(PreviewFiles.hasUsablePreview(folder));
    }

    @Test
    void unrelatedFilesDoNotCount(@TempDir Path folder) throws Exception {
        Files.write(folder.resolve("movie.mkv"), new byte[]{1});
        Files.write(folder.resolve("thumbnail.jpg"), new byte[]{1});

        assertFalse(PreviewFiles.hasUsablePreview(folder));
    }

    @Test
    void namesAreStable(@TempDir Path folder) {
        assertEquals(folder.resolve("preview.mp4"),
                PreviewFiles.previewPath(folder));
        assertEquals(folder.resolve("preview.mp4.part"),
                PreviewFiles.tempPath(folder));
    }
}
