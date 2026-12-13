package com.webvideoplayer.player.utils;

import com.webvideoplayer.player.entities.MediaItem;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

@Component
public class MediaFilePathResolver {

    public Path resolve(MediaItem mediaItem) throws IOException {

        if (mediaItem == null
                || mediaItem.getCollection() == null
                || mediaItem.getCollection().getFolder() == null
                || mediaItem.getRelativePath() == null) {
            throw new IOException("Media file information is incomplete.");
        }

        return resolve(
                mediaItem.getCollection().getFolder(),
                mediaItem.getRelativePath()
        );
    }

    /**
     * Resolves a media file from plain values, so callers that have
     * already read them from the database can resolve files without
     * keeping a transaction open.
     */
    public Path resolve(String collectionFolderValue, String relativePath)
            throws IOException {

        if (collectionFolderValue == null || relativePath == null) {
            throw new IOException("Media file information is incomplete.");
        }

        Path collectionFolder = Paths.get(
                collectionFolderValue
        ).toAbsolutePath().normalize();

        if (!Files.isDirectory(collectionFolder)) {
            throw new IOException("Collection folder does not exist.");
        }

        Path realCollectionFolder = collectionFolder.toRealPath();

        Path videoPath = collectionFolder
                .resolve(relativePath)
                .normalize();

        if (!videoPath.startsWith(collectionFolder)) {
            throw new IOException(
                    "Resolved media path is outside the collection folder."
            );
        }

        if (!Files.isRegularFile(videoPath) || !Files.isReadable(videoPath)) {
            throw new IOException("Media file does not exist or is not readable.");
        }

        Path realVideoPath = videoPath.toRealPath();

        if (!realVideoPath.startsWith(realCollectionFolder)) {
            throw new IOException(
                    "Media file resolves outside the collection folder."
            );
        }

        return realVideoPath;
    }
}