package com.webvideoplayer.player.photos;

import com.webvideoplayer.player.auth.SignedIn;
import com.webvideoplayer.player.auth.CurrentUser;
import com.webvideoplayer.player.auth.CollectionGrantRepository;
import com.webvideoplayer.player.entities.Person;
import com.webvideoplayer.player.entities.PhotoCollection;
import com.webvideoplayer.player.entities.PhotoLabel;
import com.webvideoplayer.player.entities.PhotoLabelImport;
import com.webvideoplayer.player.photos.PhotoLabelDtos.CollectionLabels;
import com.webvideoplayer.player.photos.PhotoLabelDtos.LabelRequest;
import com.webvideoplayer.player.repositories.PersonRepository;
import com.webvideoplayer.player.repositories.PhotoCollectionRepository;
import com.webvideoplayer.player.repositories.PhotoLabelImportRepository;
import com.webvideoplayer.player.repositories.PhotoLabelRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.webvideoplayer.player.repositories.PersonAliasRepository;
import com.webvideoplayer.player.services.impl.PersonResolver;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PhotoLabelTest {

    @TempDir
    Path root;

    final List<PhotoLabel> rows = new ArrayList<>();
    final List<PhotoLabelImport> seen = new ArrayList<>();
    final List<Person> actors = new ArrayList<>();
    final PhotoCollection collection = new PhotoCollection("c1", "Shoots", null);

    PhotoSearchService search;
    PhotoTaggingService tagging;

    @BeforeEach
    void setUp() throws IOException {
        SignedIn.admin();
        Files.createDirectories(root.resolve("Asha Rao at the fair"));
        Files.createDirectories(root.resolve("Evening walk"));
        Files.write(root.resolve("Asha Rao at the fair/1.jpg"), new byte[]{1});
        Files.write(root.resolve("Evening walk/asha_rao-02.jpg"), new byte[]{1});
        collection.setFolder(root.toString());

        PhotoCollectionRepository collections = mock(PhotoCollectionRepository.class);
        when(collections.findById("c1")).thenReturn(Optional.of(collection));
        when(collections.findAllByOrderByNameAsc()).thenReturn(List.of(collection));

        PhotoLabelRepository labels = mock(PhotoLabelRepository.class);
        when(labels.findByCollectionId("c1")).thenAnswer(i -> List.copyOf(rows));
        when(labels.findByCollectionIdAndAlbumPath(anyString(), anyString())).thenAnswer(i -> rows.stream()
                .filter(r -> r.getAlbumPath().equals(i.getArgument(1))).toList());
        when(labels.save(any(PhotoLabel.class))).thenAnswer(i -> {
            if (!rows.contains(i.<PhotoLabel>getArgument(0))) {
                rows.add(i.getArgument(0));
            }
            return i.getArgument(0);
        });

        PhotoLabelImportRepository imports = mock(PhotoLabelImportRepository.class);
        when(imports.findByCollectionIdAndAlbumPath(anyString(), anyString())).thenAnswer(i -> seen.stream()
                .filter(r -> r.getAlbumPath().equals(i.getArgument(1))).findFirst());
        when(imports.save(any(PhotoLabelImport.class))).thenAnswer(i -> {
            if (!seen.contains(i.<PhotoLabelImport>getArgument(0))) {
                seen.add(i.getArgument(0));
            }
            return i.getArgument(0);
        });

        actors.add(person("p1", "Asha Rao"));
        PersonRepository people = mock(PersonRepository.class);
        when(people.findAll()).thenAnswer(i -> List.copyOf(actors));
        when(people.findById("p1")).thenReturn(Optional.of(actors.get(0)));
        when(people.findByNormalizedName(anyString())).thenAnswer(i -> actors.stream()
                .filter(p -> p.getNormalizedName().equals(i.getArgument(0))).findFirst());
        when(people.save(any(Person.class))).thenAnswer(i -> {
            Person added = i.getArgument(0);
            added.setId("p" + (actors.size() + 1));
            actors.add(added);
            return added;
        });

        PhotoService photos = new PhotoService(collections, new CurrentUser(), mock(CollectionGrantRepository.class));
        PersonResolver resolver = new PersonResolver(people, mock(PersonAliasRepository.class));
        PhotoLabelService store = new PhotoLabelService(labels, imports, resolver, JsonMapper.builder().build());
        search = new PhotoSearchService(photos, store);
        tagging = new PhotoTaggingService(photos, search, store, people, resolver, new CurrentUser());
    }

    private static Person person(String id, String name) {
        Person person = new Person();
        person.setId(id);
        person.setName(name);
        person.setNormalizedName(name.toLowerCase());
        return person;
    }

    private void metadata(String album, String json, long modified) throws IOException {
        Path file = root.resolve(album).resolve("cinebox.json");
        Files.writeString(file, json);
        Files.setLastModifiedTime(file, FileTime.fromMillis(modified));
        search.forgetIndex();
    }

    private PhotoLabelDtos.AlbumLabels album(CollectionLabels all, String path) {
        return all.albums().stream().filter(a -> a.path().equals(path)).findFirst().orElseThrow();
    }

    private static LabelRequest request(String path, List<String> people, List<String> tags,
            List<String> removePeople, List<String> removeTags) {
        return new LabelRequest(List.of(path), people, tags, removePeople, removeTags);
    }

    @Test
    void importsTheFileAndNeverBringsBackWhatWasRemoved() throws IOException {
        metadata("Evening walk",
                "\uFEFF{\"people\":[\" asha  rao \",\"New Face\"],\"tags\":[\"outdoor\",\"Outdoor\",7]}", 1_000_000);

        var walk = album(tagging.collection("c1"), "Evening walk");
        assertEquals(List.of("Asha Rao", "New Face"), walk.people(), "an actor keeps the actor's spelling");
        assertEquals(List.of("outdoor"), walk.tags());

        tagging.change("c1", request("Evening walk", null, null, null, List.of("OUTDOOR")));
        metadata("Evening walk", "{\"tags\":[\"outdoor\",\"night\"]}", 2_000_000);
        assertEquals(List.of("night"), album(tagging.collection("c1"), "Evening walk").tags());

        tagging.change("c1", request("Evening walk", null, List.of("outdoor"), null, null));
        assertEquals(List.of("night", "outdoor"), album(tagging.collection("c1"), "Evening walk").tags(),
                "the user may bring one back");
    }

    @Test
    void aBrokenFileIsIgnored() throws IOException {
        metadata("Evening walk", "{not json", 1_000_000);
        assertTrue(album(tagging.collection("c1"), "Evening walk").tags().isEmpty());
    }

    @Test
    void unknownNamesAreAddedOrIgnoredOnlyWhenAsked() throws IOException {
        metadata("Evening walk", "{\"people\":[\"New Face\",\"Passer By\"]}", 1_000_000);

        assertEquals(2, tagging.collection("c1").unknownNames().size());
        assertEquals(1, actors.size(), "nothing is created by itself");

        tagging.resolveName("c1", "New Face", true);
        var after = tagging.resolveName("c1", "passer by", false);

        assertTrue(after.unknownNames().isEmpty());
        assertEquals(2, actors.size());
        assertEquals(List.of("New Face"), album(after, "Evening walk").people());
    }

    @Test
    void suggestsActorsFromNamesAndFindsAlbumsByPersonOrTag() {
        var suggestions = tagging.suggestions("c1");
        assertEquals(1, suggestions.size());
        assertEquals(2, suggestions.get(0).paths().size(), "folder name and file name");

        tagging.change("c1", request("Evening walk", List.of("Asha Rao"), List.of("golden hour"), null, null));

        assertEquals(List.of("Asha Rao at the fair"), tagging.suggestions("c1").get(0).paths());
        assertEquals("Evening walk", tagging.albumsOf("p1").get(0).path());
        assertEquals("Evening walk", search.search("golden").albums().get(0).path());

        tagging.change("c1", request("Evening walk", null, null, List.of("asha rao"), null));
        assertTrue(tagging.albumsOf("p1").isEmpty());
        assertEquals(List.of("Asha Rao at the fair"), tagging.suggestions("c1").get(0).paths(),
                "a removed name is not suggested again");
    }

    @Test
    void anUnreachableCollectionShowsAndChangesNothing() {
        tagging.change("c1", request("Evening walk", List.of("Asha Rao"), null, null, null));
        collection.setFolder(root + "-away");

        assertTrue(tagging.albumsOf("p1").isEmpty());
        assertThrows(ResponseStatusException.class, () -> tagging.collection("c1"));
        assertThrows(ResponseStatusException.class, () -> tagging.suggestions("c1"));
        assertThrows(ResponseStatusException.class,
                () -> tagging.change("c1", request("Evening walk", List.of("x"), null, null, null)));
    }

    @Test
    void onlyRealAlbumsCanBeTagged() {
        assertThrows(ResponseStatusException.class,
                () -> tagging.change("c1", request("../elsewhere", List.of("x"), null, null, null)));
    }
}
