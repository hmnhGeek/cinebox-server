package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.entities.MediaItem;
import com.webvideoplayer.player.repositories.MediaItemRepository;
import com.webvideoplayer.player.services.impl.FFprobeService.Chapter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Chapters are read from the video file when asked for, and remembered until the file changes
 * or CineBox restarts. Nothing is stored and the file is only read.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ChapterService {

    private static final int CACHED_FILES = 200;

    private final MediaItemRepository mediaItems;
    private final FFprobeService ffprobe;

    private final Map<String, List<Chapter>> cache = Collections.synchronizedMap(
            new LinkedHashMap<>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, List<Chapter>> eldest) {
                    return size() > CACHED_FILES;
                }
            });

    @Transactional(readOnly = true)
    public List<Chapter> chapters(String mediaItemId) {
        MediaItem item = mediaItems.findById(mediaItemId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Media item not found."));

        Path root = Paths.get(item.getCollection().getFolder()).toAbsolutePath().normalize();
        Path video = root.resolve(item.getRelativePath()).normalize();
        if (!video.startsWith(root)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid media item path");
        }

        try {
            String key = video + "|" + Files.getLastModifiedTime(video).toMillis() + "|" + Files.size(video);
            List<Chapter> known = cache.get(key);
            if (known == null) {
                known = ffprobe.chapters(video);
                cache.put(key, known);
            }
            return known;
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return List.of();
        } catch (IOException exception) {
            // Chapters are an extra: a file that cannot be read simply has none.
            log.warn("Could not read chapters for media item {}", mediaItemId);
            return List.of();
        }
    }
}
