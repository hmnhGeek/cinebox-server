package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.photos.PhotoService;
import org.springframework.http.HttpStatus;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;

/** A photo from an album, handed to profile storage in the same shape as an upload. */
record AlbumImage(byte[] bytes, String contentType) implements MultipartFile {

    private static final long MAX_ORIGINAL = 15L * 1024 * 1024;
    private static final int LARGE = 1600;

    /** The original when profile storage accepts it, otherwise a large JPEG of it. */
    static AlbumImage of(PhotoService photos, String collectionId, String path, String imageId) {
        String album = path == null ? "" : path;
        // Both calls reject anything that is not a photo inside an available collection.
        PhotoService.Served original = photos.image(collectionId, album, imageId, 0);
        try {
            boolean plain = "image/jpeg".equals(original.contentType())
                    || "image/png".equals(original.contentType());
            if (plain && Files.size(original.file()) <= MAX_ORIGINAL) {
                return new AlbumImage(Files.readAllBytes(original.file()), original.contentType());
            }
            PhotoService.Served smaller = photos.image(collectionId, album, imageId, LARGE);
            return new AlbumImage(smaller.bytes() != null ? smaller.bytes() : Files.readAllBytes(smaller.file()),
                    smaller.contentType());
        } catch (IOException ex) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "That photo cannot be read");
        }
    }

    @Override
    public String getName() {
        return "file";
    }

    @Override
    public String getOriginalFilename() {
        return "album-photo";
    }

    @Override
    public String getContentType() {
        return contentType;
    }

    @Override
    public boolean isEmpty() {
        return bytes.length == 0;
    }

    @Override
    public long getSize() {
        return bytes.length;
    }

    @Override
    public byte[] getBytes() {
        return bytes;
    }

    @Override
    public InputStream getInputStream() {
        return new ByteArrayInputStream(bytes);
    }

    @Override
    public void transferTo(File destination) {
        throw new UnsupportedOperationException();
    }
}
