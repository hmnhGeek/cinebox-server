package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.utils.FfmpegExecutables;
import com.webvideoplayer.player.utils.PreviewFiles;
import com.webvideoplayer.player.utils.VideoDurationUtils;
import com.webvideoplayer.player.utils.VideoFolders;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReadWriteLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.BooleanSupplier;
import java.util.regex.Pattern;

/**
 * The picture of one video in a videos collection. An image of the same name beside the video
 * wins. Otherwise a frame is saved, the first time it is asked for, in a hidden
 * {@code .cinebox-thumbs} folder beside the video. Nothing else in the folder is written.
 */
@Slf4j
@Service
public class VideoThumbnailService {

    static final String THUMB_FOLDER = ".cinebox-thumbs";

    private static final List<String> IMAGE_EXTENSIONS = List.of(".jpg", ".jpeg", ".png", ".webp");

    /** Frames read at once, so opening a large folder does not take over the computer. */
    private final Semaphore turns = new Semaphore(2);

    /* Making a picture reads, clearing a deleted collection writes: the clearing waits for
     * pictures being made, and one still queued then sees its video is gone. */
    private final ReadWriteLock writing = new ReentrantReadWriteLock(true);

    /** Videos that gave no frame, with their date then, so they are not tried on every visit. */
    private final Map<Path, Long> failed = new ConcurrentHashMap<>();

    public Optional<Path> thumbnail(Path collectionFolder, Path video,
                                    BooleanSupplier stillListed) throws IOException {
        // Real paths, so a link cannot lead outside the collection.
        if (!Files.isRegularFile(video)
                || !video.toRealPath().startsWith(collectionFolder.toRealPath())) {
            return Optional.empty();
        }

        Path folder = video.getParent();
        String fileName = video.getFileName().toString();
        String base = fileName.substring(0, fileName.lastIndexOf('.'));

        for (String extension : IMAGE_EXTENSIONS) {
            Path own = folder.resolve(base + extension);
            if (Files.isRegularFile(own, LinkOption.NOFOLLOW_LINKS)) {
                return Optional.of(own);
            }
        }

        Path cache = folder.resolve(THUMB_FOLDER);
        if (Files.isSymbolicLink(cache)) {
            return Optional.empty();
        }

        // A frame the administrator picked wins over the automatic one.
        Path picked = picked(video);
        if (Files.isRegularFile(picked, LinkOption.NOFOLLOW_LINKS)) {
            return Optional.of(picked);
        }

        Path saved = cache.resolve(fileName + ".jpg");
        long modified = Files.getLastModifiedTime(video).toMillis();

        if (isCurrent(saved, modified)) {
            return Optional.of(saved);
        }
        if (Long.valueOf(modified).equals(failed.get(video))) {
            return Optional.empty();
        }

        try {
            turns.acquire();
            writing.readLock().lock();
            try {
                // The collection may have been deleted while this waited its turn.
                if (!stillListed.getAsBoolean()) {
                    return Optional.empty();
                }
                if (!isCurrent(saved, modified)) {
                    create(video, saved, null);
                }
                return Optional.of(saved);
            } finally {
                writing.readLock().unlock();
                turns.release();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        } catch (IOException e) {
            log.warn("No thumbnail for {}: {}", video, e.getMessage());
            failed.put(video, modified);
            return Optional.empty();
        }
    }

    private static boolean isCurrent(Path saved, long videoModified) throws IOException {
        return Files.isRegularFile(saved, LinkOption.NOFOLLOW_LINKS)
                && Files.getLastModifiedTime(saved).toMillis() >= videoModified;
    }

    /**
     * Saves the frame at {@code seconds} as this video's thumbnail, or with null forgets the
     * chosen one. False when it could not be done.
     */
    public boolean choose(Path collectionFolder, Path video, Double seconds) throws IOException {
        if (!Files.isRegularFile(video)
                || !video.toRealPath().startsWith(collectionFolder.toRealPath())
                || Files.isSymbolicLink(picked(video).getParent())) {
            return false;
        }

        if (seconds == null) {
            // Only the picture CineBox saved.
            Files.deleteIfExists(picked(video));
            return true;
        }

        try {
            turns.acquire();
            writing.readLock().lock();
            try {
                create(video, picked(video), seconds);
                return true;
            } finally {
                writing.readLock().unlock();
                turns.release();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (IOException e) {
            log.warn("No thumbnail for {}: {}", video, e.getMessage());
            return false;
        }
    }

    /* The names CineBox gives what it saves. All carry the video's own extension, so photo
     * thumbnails, which share the folder name, and anything a person put there do not match. */
    private static final Pattern MADE_THUMBNAIL = Pattern.compile(
            "(?i).+\\.(mp4|mkv|avi|mov|webm|m4v|ts)(\\.picked)?\\.jpg|thumb\\d+\\.part");
    private static final Pattern MADE_PREVIEW = Pattern.compile(
            "(?i).+\\.(mp4|mkv|avi|mov|webm|m4v|ts)\\.mp4(\\.part)?");

    /**
     * Removes the pictures and previews CineBox saved under a videos collection's folder, and
     * the hidden folders once empty. Folders under {@code keep} belong to another collection.
     */
    public void removeGenerated(Path collectionFolder, List<Path> keep) {
        writing.writeLock().lock();
        try {
            List<Path> kept = new ArrayList<>();
            for (Path other : keep) {
                if (Files.isDirectory(other)) {
                    kept.add(other.toRealPath());
                }
            }

            for (Path folder : VideoFolders.folders(collectionFolder)) {
                if (kept.stream().noneMatch(folder::startsWith)) {
                    removeMade(folder.resolve(THUMB_FOLDER), MADE_THUMBNAIL);
                    removeMade(folder.resolve(PreviewFiles.VIDEO_PREVIEW_FOLDER), MADE_PREVIEW);
                }
            }
        } catch (IOException e) {
            // An unavailable folder keeps its files; the collection is removed all the same.
            log.warn("Saved pictures and previews were not removed: {}", e.getMessage());
        } finally {
            writing.writeLock().unlock();
        }
    }

    private static void removeMade(Path folder, Pattern made) {
        if (!Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }

        boolean empty = true;
        try (DirectoryStream<Path> files = Files.newDirectoryStream(folder)) {
            for (Path file : files) {
                if (Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
                        && made.matcher(file.getFileName().toString()).matches()) {
                    Files.delete(file);
                } else {
                    empty = false;
                }
            }
        } catch (IOException e) {
            log.warn("Could not clear {}: {}", folder, e.getMessage());
            return;
        }

        if (empty) {
            try {
                Files.delete(folder);
            } catch (IOException e) {
                log.warn("Could not remove {}: {}", folder, e.getMessage());
            }
        }
    }

    /** Keeps the saved pictures and preview with a video that was renamed or moved. */
    public void follow(Path from, Path to) {
        move(saved(from), saved(to));
        move(picked(from), picked(to));
        move(PreviewFiles.videoPreviewPath(from), PreviewFiles.videoPreviewPath(to));
    }

    private static void move(Path from, Path to) {
        try {
            if (Files.isRegularFile(from, LinkOption.NOFOLLOW_LINKS) && Files.notExists(to)
                    && !Files.isSymbolicLink(from.getParent())) {
                Files.createDirectories(to.getParent());
                Files.move(from, to);
            }
        } catch (IOException e) {
            log.warn("Could not move {}: {}", from, e.getMessage());
        }
    }

    private static Path saved(Path video) {
        return video.resolveSibling(THUMB_FOLDER).resolve(video.getFileName() + ".jpg");
    }

    private static Path picked(Path video) {
        return video.resolveSibling(THUMB_FOLDER).resolve(video.getFileName() + ".picked.jpg");
    }

    private void create(Path video, Path saved, Double chosenSecond)
            throws IOException, InterruptedException {
        Files.createDirectories(saved.getParent());

        double at = 0;
        if (chosenSecond != null) {
            at = chosenSecond;
        } else {
            try {
                at = VideoDurationUtils.getDuration(video) * 0.2;
            } catch (IOException unknownLength) {
                // The first frame will do.
            }
        }

        // Written under another name first, so a half-made picture is never served.
        Path part = Files.createTempFile(saved.getParent(), "thumb", ".part");

        try {
            Process process = new ProcessBuilder(
                    FfmpegExecutables.ffmpeg(), "-v", "error", "-y",
                    "-ss", String.format(Locale.ROOT, "%.2f", at),
                    "-i", video.toString(),
                    "-frames:v", "1",
                    "-vf", "scale='min(640,iw)':-2",
                    "-c:v", "mjpeg", "-q:v", "4", "-f", "image2", "-update", "1",
                    part.toString())
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start();

            try {
                if (!process.waitFor(30, TimeUnit.SECONDS)) {
                    throw new IOException("ffmpeg took too long");
                }
            } finally {
                process.destroyForcibly();
            }

            if (process.exitValue() != 0 || Files.size(part) == 0) {
                throw new IOException("ffmpeg could not read a frame");
            }

            try {
                Files.move(part, saved, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(part, saved, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            // Only the temporary file created above.
            Files.deleteIfExists(part);
        }
    }
}
