package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.dto.BulkDetails;
import com.webvideoplayer.player.entities.Collection;
import com.webvideoplayer.player.entities.MediaItem;
import com.webvideoplayer.player.enums.CollectionType;
import com.webvideoplayer.player.repositories.CollectionRepository;
import com.webvideoplayer.player.repositories.MediaItemRepository;
import com.webvideoplayer.player.utils.VideoDurationUtils;
import com.webvideoplayer.player.utils.VideoFolders;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mockStatic;

/** A videos collection lists files in every sub-folder and keeps a record through a rename. */
@SpringBootTest
class VideosCollectionTest {

    private static final Path DIR;

    static {
        try {
            DIR = Files.createTempDirectory("cinebox-videos-test");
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
    @Autowired CollectionService catalogue;
    @Autowired VideoThumbnailService thumbnails;
    @Autowired MediaMetadataManagementService metadata;

    @Test
    void namesVideosFromTheirFiles() {
        assertEquals("15 Mar 2024, 18:30", VideoFolders.titleFor("VID_20240315_183000.mp4"));
        assertEquals("Beach trip day2", VideoFolders.titleFor("beach_trip_day2.mp4"));
        assertEquals("My holiday clip", VideoFolders.titleFor("my.holiday.clip.mkv"));
        assertEquals("Take 2.5 final", VideoFolders.titleFor("take 2.5 final.mp4"));
        assertEquals("99999999 999999", VideoFolders.titleFor("99999999_999999.mp4"));
    }

    @Test
    void scansSubFoldersAndFollowsARenamedFile() throws Exception {
        Path root = Files.createDirectories(DIR.resolve("videos"));
        video(root, "top.mp4", "a");
        video(root, "Goa/2024/sunset.mp4", "bb");
        video(root, "hero_images/not-a-video.mp4", "ccc");
        video(root, ".cinebox-previews/top.mp4.mp4", "dddd");
        video(root, "notes.txt", "e");
        String id = collections.save(new Collection(
                null, "Mine", root.toString(), "x", CollectionType.VIDEOS.name())).getId();

        sync(id);
        assertEquals("Goa/2024/sunset.mp4", byTitle(id).get("Sunset").getRelativePath());
        assertEquals(2, byTitle(id).size());

        // The folder filter takes a folder's own videos, and special characters literally.
        assertEquals(java.util.List.of("Goa/2024"),
                catalogue.getFolders(id).stream().map(f -> f.path()).toList());
        assertEquals(1, items.findPageInFolder(id, "Goa/2024/%", "Goa/2024/%/%",
                PageRequest.of(0, 10)).getTotalElements());
        assertEquals(0, items.findPageInFolder(id, "Goa/%", "Goa/%/%",
                PageRequest.of(0, 10)).getTotalElements());

        // Moved and renamed: the same record, with the new name.
        String sunsetId = byTitle(id).get("Sunset").getId();
        Files.move(root.resolve("Goa/2024/sunset.mp4"), root.resolve("evening.mp4"));
        sync(id);
        assertEquals(sunsetId, byTitle(id).get("Evening").getId());

        // An edited title stays.
        MediaItem top = byTitle(id).get("Top");
        top.setTitle("Birthday");
        items.save(top);
        Files.move(root.resolve("top.mp4"), root.resolve("renamed.mp4"));
        sync(id);
        assertEquals("renamed.mp4", byTitle(id).get("Birthday").getRelativePath());

        // One deleted file leaves the list.
        Files.delete(root.resolve("evening.mp4"));
        sync(id);
        assertEquals(1, byTitle(id).size());

        // A folder that looks empty removes nothing.
        Files.delete(root.resolve("renamed.mp4"));
        sync(id);
        assertEquals(1, byTitle(id).size());
        assertTrue(Files.exists(root.resolve("notes.txt")));
    }

    @Test
    void addsNamesToSeveralVideosAndKeepsWhatTheyHave() throws Exception {
        Path root = Files.createDirectories(DIR.resolve("tagged"));
        video(root, "one.mp4", "1");
        video(root, "two.mp4", "22");
        String id = collections.save(new Collection(
                null, "Tagged", root.toString(), "x", CollectionType.VIDEOS.name())).getId();
        sync(id);
        var ids = byTitle(id).values().stream().map(MediaItem::getId).toList();

        metadata.addToVideos(new BulkDetails(ids, java.util.List.of("Goa"),
                java.util.List.of("Asha"), java.util.List.of()));
        metadata.addToVideos(new BulkDetails(ids, java.util.List.of("goa", "Sea"),
                java.util.List.of(), java.util.List.of("Home")));

        metadata.removeFromVideos(new BulkDetails(ids, java.util.List.of("SEA", "absent"),
                java.util.List.of(), java.util.List.of()));

        var details = metadata.getMetadata(ids.getFirst());
        assertEquals(java.util.List.of("Goa"),
                details.getTags().stream().map(t -> t.getName()).toList());
        assertEquals("Asha", details.getActors().getFirst().getName());
        assertEquals("Home", details.getStudios().getFirst().getName());
    }

    @Test
    void anUnavailableFolderIsHiddenAndNothingIsForgotten() throws Exception {
        Path root = Files.createDirectories(DIR.resolve("removable"));
        video(root, "trip/one.mp4", "1");
        String id = collections.save(new Collection(
                null, "Away", root.toString(), "x", CollectionType.VIDEOS.name())).getId();
        sync(id);

        Files.move(root, DIR.resolve("unplugged"));

        assertThrows(IOException.class, () -> sync(id));
        assertEquals(1, byTitle(id).size());
        assertTrue(catalogue.getAllAvailableCollections().stream()
                .noneMatch(c -> c.getId().equals(id)));

        // Back again, with the same record.
        Files.move(DIR.resolve("unplugged"), root);
        sync(id);
        assertEquals(1, byTitle(id).size());
    }

    @Test
    void deletingACollectionRemovesOnlyWhatCineBoxMade() throws Exception {
        Path root = Files.createDirectories(DIR.resolve("cleared"));
        String[] made = {".cinebox-thumbs/one.mp4.jpg", "trip/.cinebox-thumbs/two.mov.picked.jpg",
                "trip/.cinebox-previews/two.mov.mp4"};
        // The videos, a photo thumbnail and a file of the person's own stay.
        String[] theirs = {"one.mp4", "trip/two.mov", ".cinebox-thumbs/photo.jpg.320.jpg",
                "trip/.cinebox-previews/notes.txt"};
        for (String path : made) video(root, path, "x");
        for (String path : theirs) video(root, path, "x");
        var collection = collections.save(new Collection(
                null, "Cleared", root.toString(), "x", CollectionType.VIDEOS.name()));

        collections.delete(collection);
        catalogue.removeGeneratedFiles(collection);

        for (String path : made) assertTrue(Files.notExists(root.resolve(path)), path);
        for (String path : theirs) assertTrue(Files.exists(root.resolve(path)), path);
    }

    @Test
    void aPictureAskedForAfterDeletionIsNotMade() throws Exception {
        Path root = Files.createDirectories(DIR.resolve("late"));
        video(root, "one.mp4", "x");

        assertTrue(thumbnails.thumbnail(root, root.resolve("one.mp4"), () -> false).isEmpty());
        assertTrue(Files.notExists(root.resolve(".cinebox-thumbs/one.mp4.jpg")));
    }

    private void sync(String id) throws IOException {
        try (MockedStatic<VideoDurationUtils> probe = mockStatic(VideoDurationUtils.class)) {
            probe.when(() -> VideoDurationUtils.getDuration(any())).thenReturn(30.0);
            sync.synchronizeCollection(id);
        }
    }

    private void video(Path root, String path, String content) throws IOException {
        Path file = root.resolve(path);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
    }

    private Map<String, MediaItem> byTitle(String collectionId) {
        return items.findAll().stream()
                .filter(item -> item.getCollection().getId().equals(collectionId))
                .collect(Collectors.toMap(MediaItem::getTitle, Function.identity()));
    }
}
