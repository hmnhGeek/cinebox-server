package com.webvideoplayer.player.photos;

import com.webvideoplayer.player.entities.Person;
import com.webvideoplayer.player.entities.PhotoLabel;
import com.webvideoplayer.player.entities.PhotoLabelImport;
import com.webvideoplayer.player.repositories.PhotoLabelImportRepository;
import com.webvideoplayer.player.repositories.PhotoLabelRepository;
import com.webvideoplayer.player.services.impl.PersonResolver;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The people and tags on photo albums. CineBox's database is the source of truth; an album's
 * {@code cinebox.json} is only something to import from, and is never written.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PhotoLabelService {

    static final String FILE_NAME = "cinebox.json";
    static final String PERSON = "PERSON";
    static final String TAG = "TAG";
    static final int MAX_LABEL = 80;
    private static final int MAX_FILE_BYTES = 64 * 1024;
    private static final int MAX_PER_KIND = 50;

    private final PhotoLabelRepository labels;
    private final PhotoLabelImportRepository imports;
    private final PersonResolver resolver;
    private final ObjectMapper json;

    /** Trims and tidies a name or tag; empty when there is nothing usable. */
    static String clean(Object value) {
        if (!(value instanceof String text)) {
            return "";
        }
        String tidy = text.replaceAll("[\\p{Cntrl}\\s]+", " ").trim();
        return tidy.length() > MAX_LABEL ? tidy.substring(0, MAX_LABEL).trim() : tidy;
    }

    static String key(String label) {
        return label.toLowerCase(Locale.ROOT);
    }

    /** Everything that is currently on the albums of a collection. */
    List<PhotoLabel> of(String collectionId) {
        return labels.findByCollectionId(collectionId).stream().filter(l -> !l.isRemoved()).toList();
    }

    /** Including removed ones. */
    List<PhotoLabel> all(String collectionId) {
        return labels.findByCollectionId(collectionId);
    }

    void link(List<PhotoLabel> matching, Person person) {
        matching.forEach(label -> {
            label.setPersonId(person.getId());
            label.setLabel(person.getName());
            labels.save(label);
        });
    }

    /**
     * Reads the album's metadata file when it is new or has changed. Entries are only ever added:
     * anything the user removed stays removed. A broken file is skipped and tried again once changed.
     */
    synchronized void importFile(String collectionId, String albumPath, Path dir) {
        Path file = dir.resolve(FILE_NAME);
        try {
            BasicFileAttributes attrs;
            try {
                attrs = Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            } catch (IOException ex) {
                return; // no file
            }
            if (!attrs.isRegularFile() || attrs.size() > MAX_FILE_BYTES) {
                return;
            }
            long modified = attrs.lastModifiedTime().toMillis();
            PhotoLabelImport seen = imports.findByCollectionIdAndAlbumPath(collectionId, albumPath).orElse(null);
            if (seen != null && seen.getFileModified() == modified) {
                return;
            }
            String text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
            if (text.startsWith("\uFEFF")) {
                text = text.substring(1);
            }
            Map<?, ?> data = null;
            try {
                data = json.readValue(text, Map.class);
            } catch (RuntimeException ex) {
                log.warn("A photo metadata file could not be read and was skipped");
            }
            if (data != null) {
                add(collectionId, albumPath, PERSON, list(data.get("people")), false);
                add(collectionId, albumPath, TAG, list(data.get("tags")), false);
            }
            if (seen == null) {
                seen = new PhotoLabelImport();
                seen.setCollectionId(collectionId);
                seen.setAlbumPath(albumPath);
            }
            seen.setFileModified(modified);
            imports.save(seen);
        } catch (IOException | RuntimeException ex) {
            // Tried again the next time the album is read.
            log.warn("A photo metadata file was not imported: {}", ex.getClass().getSimpleName());
        }
    }

    private static List<?> list(Object value) {
        return value instanceof List<?> items ? items.subList(0, Math.min(items.size(), MAX_PER_KIND)) : List.of();
    }

    /**
     * Adds names or tags to one album.
     *
     * @param byUser whether the user asked for it, which brings back one they removed earlier
     */
    synchronized void add(String collectionId, String albumPath, String kind, List<?> values, boolean byUser) {
        if (values.isEmpty()) {
            return;
        }
        List<PhotoLabel> existing = new ArrayList<>(labels.findByCollectionIdAndAlbumPath(collectionId, albumPath));
        for (Object value : values) {
            String label = clean(value);
            if (label.isEmpty()) {
                continue;
            }
            Person person = PERSON.equals(kind) ? resolver.find(key(label)).orElse(null) : null;
            // A name that was merged into another actor is that actor's name from now on.
            String key = person == null ? key(label) : person.getNormalizedName();
            PhotoLabel found = existing.stream()
                    .filter(l -> l.getKind().equals(kind) && l.getLabelKey().equals(key))
                    .findFirst().orElse(null);
            if (found != null) {
                if (byUser && found.isRemoved()) {
                    found.setRemoved(false);
                    labels.save(found);
                }
                continue;
            }
            PhotoLabel added = new PhotoLabel();
            added.setCollectionId(collectionId);
            added.setAlbumPath(albumPath);
            added.setKind(kind);
            added.setLabel(person == null ? label : person.getName());
            added.setLabelKey(key);
            added.setPersonId(person == null ? null : person.getId());
            labels.save(added);
            existing.add(added);
        }
    }

    synchronized void remove(String collectionId, String albumPath, String kind, List<?> values) {
        if (values.isEmpty()) {
            return;
        }
        List<String> keys = values.stream().map(v -> key(clean(v))).toList();
        for (PhotoLabel label : labels.findByCollectionIdAndAlbumPath(collectionId, albumPath)) {
            if (label.getKind().equals(kind) && keys.contains(label.getLabelKey()) && !label.isRemoved()) {
                label.setRemoved(true);
                labels.save(label);
            }
        }
    }

    /** Drops everything stored for a collection that was removed from CineBox. */
    public void forget(String collectionId) {
        labels.deleteByCollectionId(collectionId);
        imports.deleteByCollectionId(collectionId);
    }
}
