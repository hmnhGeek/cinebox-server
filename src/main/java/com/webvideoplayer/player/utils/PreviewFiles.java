package com.webvideoplayer.player.utils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.stream.Stream;

/**
 * Names and checks for the hover preview stored next to each movie.
 *
 * <p>A preview always lives in the movie's own folder as
 * {@code preview.mp4}. While it is being written the data goes to
 * {@code preview.mp4.part}, which is renamed only when complete, so a
 * half-written file is never mistaken for a preview.</p>
 */
public final class PreviewFiles {

    public static final String PREVIEW_NAME = "preview.mp4";
    public static final String TEMP_NAME = "preview.mp4.part";

    /** Where videos collections keep their previews, beside the videos. */
    public static final String VIDEO_PREVIEW_FOLDER = ".cinebox-previews";

    private PreviewFiles() {
    }

    /** The preview of one video in a videos collection; videos there share their folder. */
    public static Path videoPreviewPath(Path video) {
        return video.resolveSibling(VIDEO_PREVIEW_FOLDER)
                .resolve(video.getFileName() + ".mp4");
    }

    public static boolean isUsableFile(Path preview) {
        try {
            return Files.isRegularFile(preview) && Files.size(preview) > 0;
        } catch (IOException e) {
            return false;
        }
    }

    public static Path previewPath(Path movieFolder) {
        return movieFolder.resolve(PREVIEW_NAME);
    }

    public static Path tempPath(Path movieFolder) {
        return movieFolder.resolve(TEMP_NAME);
    }

    /**
     * True when the folder holds a usable preview: a non-empty regular
     * file whose base name is "preview" (the same rule the file-serving
     * endpoint uses). Empty files, left by older failed runs, do not count.
     */
    public static boolean hasUsablePreview(Path movieFolder) {

        if (movieFolder == null || !Files.isDirectory(movieFolder)) {
            return false;
        }

        try (Stream<Path> files = Files.list(movieFolder)) {
            return files.anyMatch(PreviewFiles::isUsablePreviewFile);
        } catch (IOException e) {
            return false;
        }
    }

    private static boolean isUsablePreviewFile(Path path) {

        if (!Files.isRegularFile(path)) {
            return false;
        }

        String name = path.getFileName().toString();
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;

        if (!base.toLowerCase(Locale.ROOT).equals("preview")) {
            return false;
        }

        try {
            return Files.size(path) > 0;
        } catch (IOException e) {
            return false;
        }
    }
}
