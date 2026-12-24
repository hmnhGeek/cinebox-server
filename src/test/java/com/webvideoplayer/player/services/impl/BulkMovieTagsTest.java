package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.dto.BulkDetails;
import com.webvideoplayer.player.dto.BulkResult;
import com.webvideoplayer.player.entities.Collection;
import com.webvideoplayer.player.entities.MediaItem;
import com.webvideoplayer.player.repositories.CollectionRepository;
import com.webvideoplayer.player.repositories.MediaItemRepository;
import com.webvideoplayer.player.utils.VideoDurationUtils;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mockStatic;

/** Tags on several films at once: no duplicates, nothing else in the NFO touched. */
@SpringBootTest
class BulkMovieTagsTest {

    private static final Path DIR;

    static {
        try {
            DIR = Files.createTempDirectory("cinebox-bulk-tags-test");
        } catch (IOException ex) {
            throw new ExceptionInInitializerError(ex);
        }
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("cinebox.database.path", () -> DIR.resolve("test.db").toString());
        r.add("cinebox.database.key-file", () -> DIR.resolve("db.key").toString());
        r.add("cinebox.person-profiles.storage.root", () -> DIR.resolve("profiles").toString());
        r.add("cinebox.person-profiles.storage.key-file", () -> DIR.resolve("img.key").toString());
    }

    @Autowired CollectionRepository collections;
    @Autowired MediaItemRepository items;
    @Autowired MediaCatalogSyncService sync;
    @Autowired MediaMetadataManagementService metadata;
    @Autowired NfoSyncService nfo;

    @Test
    void changesOnlyTheTagsThatNeedIt() throws Exception {
        Path root = Files.createDirectories(DIR.resolve("films"));
        Path first = film(root, "Alpha", "<tag>Heist</tag><custom>keep me</custom>");
        Path second = film(root, "Beta", "");
        String id = collections.save(new Collection(
                null, "Films", root.toString(), "x", null)).getId();

        try (MockedStatic<VideoDurationUtils> durations = mockStatic(VideoDurationUtils.class)) {
            durations.when(() -> VideoDurationUtils.getDuration(any())).thenReturn(30.0);
            sync.synchronizeCollection(id);
        }

        List<String> ids = items.findAll().stream()
                .filter(item -> item.getCollection().getId().equals(id))
                .sorted(Comparator.comparing(MediaItem::getTitle))
                .map(MediaItem::getId)
                .toList();
        assertEquals(2, ids.size());
        String untouched = Files.readString(first);

        // Alpha has it already, in another spelling; only Beta changes.
        BulkResult added = metadata.addToMany(tags(ids, "heist"));
        follow(added);
        assertEquals(1, added.updated());
        assertEquals(1, added.unchanged());
        assertEquals(untouched, Files.readString(first));
        assertEquals(List.of("Heist"), names(ids.get(1)));
        assertTrue(Files.readString(second).contains("<tag>Heist</tag>"));

        BulkResult more = metadata.addToMany(tags(ids, "Night"));
        follow(more);
        assertEquals(2, more.updated());

        // Only Alpha still has Night after this; Beta lacks "absent" and is left alone.
        BulkResult removed = metadata.removeFromMany(tags(ids, "HEIST", "absent"));
        follow(removed);
        assertEquals(2, removed.updated());
        assertEquals(List.of("Night"), names(ids.get(0)));
        String after = Files.readString(first);
        assertTrue(after.contains("<custom>keep me</custom>") && after.contains("<tag>Night</tag>"));
        assertTrue(!after.contains("Heist"));

        BulkResult nothing = metadata.removeFromMany(tags(ids, "absent"));
        assertEquals(0, nothing.updated());
        assertEquals(2, nothing.unchanged());

        assertThrows(IllegalArgumentException.class, () -> metadata.addToMany(
                new BulkDetails(ids, List.of(), List.of("Someone"), List.of())));
    }

    private void follow(BulkResult result) {
        result.tagChanges().forEach(change -> assertEquals("SYNCED",
                nfo.changeTags(change.mediaItemId(), change.added(), change.removed()).getStatus()));
    }

    private List<String> names(String id) {
        return metadata.getMetadata(id).getTags().stream().map(tag -> tag.getName()).toList();
    }

    private static BulkDetails tags(List<String> ids, String... names) {
        return new BulkDetails(ids, List.of(names), null, null);
    }

    private static Path film(Path root, String name, String extra) throws IOException {
        Path folder = Files.createDirectories(root.resolve(name));
        Files.writeString(folder.resolve(name + ".mp4"), name);
        return Files.writeString(folder.resolve(name + ".nfo"),
                "<movie><title>" + name + "</title><plot>Kept.</plot>" + extra + "</movie>");
    }
}
