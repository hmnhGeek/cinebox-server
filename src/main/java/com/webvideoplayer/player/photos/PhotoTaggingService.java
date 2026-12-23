package com.webvideoplayer.player.photos;

import com.webvideoplayer.player.auth.CurrentUser;
import com.webvideoplayer.player.entities.Person;
import com.webvideoplayer.player.entities.PhotoLabel;
import com.webvideoplayer.player.photos.PhotoDtos.CoverDTO;
import com.webvideoplayer.player.photos.PhotoLabelDtos.AlbumLabels;
import com.webvideoplayer.player.photos.PhotoLabelDtos.CollectionLabels;
import com.webvideoplayer.player.photos.PhotoLabelDtos.LabelRequest;
import com.webvideoplayer.player.photos.PhotoLabelDtos.NamedPerson;
import com.webvideoplayer.player.photos.PhotoLabelDtos.OneAlbum;
import com.webvideoplayer.player.photos.PhotoLabelDtos.PersonAlbum;
import com.webvideoplayer.player.photos.PhotoLabelDtos.Suggestion;
import com.webvideoplayer.player.photos.PhotoLabelDtos.UnknownName;
import com.webvideoplayer.player.repositories.PersonRepository;
import com.webvideoplayer.player.services.impl.PersonResolver;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Tagging screens and actor pages. Only albums that exist in a reachable collection are ever
 * listed or changed, so a disconnected folder shows nothing.
 */
@Service
@RequiredArgsConstructor
public class PhotoTaggingService {

    private static final int MAX_PATHS = 2000;
    private static final int MAX_LABELS = 30;
    private static final int MIN_SUGGESTED_NAME = 4;
    private static final int MAX_PERSON_ALBUMS = 200;

    private final PhotoService photos;
    private final PhotoSearchService search;
    private final PhotoLabelService labels;
    private final PersonRepository people;
    private final PersonResolver resolver;
    private final CurrentUser currentUser;

    /** Every album of a collection with its people and tags, plus what can be done about them. */
    public CollectionLabels collection(String collectionId) {
        PhotoService.Root root = root(collectionId);
        List<PhotoSearchService.Folder> folders = albums(root);
        Map<String, List<PhotoLabel>> byAlbum = byAlbum(collectionId);

        List<Person> actors = people.findAll();
        Set<String> actorKeys = new HashSet<>();
        actors.forEach(p -> actorKeys.add(p.getNormalizedName()));

        List<AlbumLabels> out = new ArrayList<>();
        Map<String, UnknownName> unknown = new LinkedHashMap<>();
        Set<String> tags = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);

        for (PhotoSearchService.Folder folder : folders) {
            List<String> named = new ArrayList<>();
            List<String> tagged = new ArrayList<>();
            for (PhotoLabel label : byAlbum.getOrDefault(folder.path(), List.of())) {
                if (PhotoLabelService.TAG.equals(label.getKind())) {
                    tagged.add(label.getLabel());
                    tags.add(label.getLabel());
                    continue;
                }
                named.add(label.getLabel());
                if (label.getPersonId() == null && !actorKeys.contains(label.getLabelKey())) {
                    unknown.merge(label.getLabelKey(), new UnknownName(label.getLabel(), 1),
                            (a, b) -> new UnknownName(a.name(), a.albums() + 1));
                }
            }
            out.add(new AlbumLabels(folder.path(), folder.name(), folder.photoNames().size(),
                    cover(collectionId, folder), named, tagged));
        }

        return new CollectionLabels(collectionId, root.collection().getName(), out,
                unknown.values().stream().sorted(Comparator.comparingInt(UnknownName::albums).reversed()).toList(),
                // Every name in CineBox, offered while tagging, which only an administrator does. A member
                // would otherwise read the names of people in collections they were not given.
                currentUser.isAdmin()
                        ? actors.stream().map(Person::getName).sorted(String.CASE_INSENSITIVE_ORDER).toList()
                        : List.of(),
                List.copyOf(tags));
    }

    /** The people and tags on one album; nothing for a folder that holds no photos. */
    public OneAlbum album(String collectionId, String path) {
        PhotoService.Root root = root(collectionId);
        List<NamedPerson> named = new ArrayList<>();
        List<String> tags = new ArrayList<>();
        if (albums(root).stream().noneMatch(f -> f.path().equals(path))) {
            return new OneAlbum(named, tags);
        }
        for (PhotoLabel label : byAlbum(collectionId).getOrDefault(path, List.of())) {
            if (PhotoLabelService.TAG.equals(label.getKind())) {
                tags.add(label.getLabel());
                continue;
            }
            Person person = label.getPersonId() == null ? null
                    : people.findById(label.getPersonId()).orElse(null);
            if (person == null) {
                person = resolver.find(label.getLabelKey()).orElse(null);
            }
            named.add(new NamedPerson(label.getLabel(), person == null ? null : person.getId()));
        }
        return new OneAlbum(named, tags);
    }

    /** Actors whose name appears in an album's folder or file names and is not on it yet. */
    public List<Suggestion> suggestions(String collectionId) {
        PhotoService.Root root = root(collectionId);
        List<PhotoSearchService.Folder> folders = albums(root);

        // Removed ones count as handled too, so they are not offered again.
        Set<String> handled = new HashSet<>();
        labels.all(collectionId).stream()
                .filter(l -> PhotoLabelService.PERSON.equals(l.getKind()))
                .forEach(l -> handled.add(l.getAlbumPath() + "\n" + l.getLabelKey()));

        List<String> texts = folders.stream()
                .map(f -> words(f.name() + " " + String.join(" ", f.photoNames())))
                .toList();

        List<Suggestion> out = new ArrayList<>();
        for (Person person : people.findAll()) {
            String name = words(person.getName());
            if (name.strip().length() < MIN_SUGGESTED_NAME) {
                continue;
            }
            List<String> paths = new ArrayList<>();
            for (int i = 0; i < folders.size(); i++) {
                String path = folders.get(i).path();
                if (texts.get(i).contains(name) && !handled.contains(path + "\n" + person.getNormalizedName())) {
                    paths.add(path);
                }
            }
            if (!paths.isEmpty()) {
                out.add(new Suggestion(person.getName(), paths));
            }
        }
        out.sort(Comparator.comparingInt((Suggestion s) -> s.paths().size()).reversed()
                .thenComparing(Suggestion::name, String.CASE_INSENSITIVE_ORDER));
        return out;
    }

    /** Lower-case words only, padded so that whole words can be matched. */
    private static String words(String text) {
        return " " + text.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{M}\\p{N}]+", " ").trim() + " ";
    }

    public CollectionLabels change(String collectionId, LabelRequest request) {
        PhotoService.Root root = root(collectionId);
        Set<String> known = new HashSet<>();
        albums(root).forEach(f -> known.add(f.path()));

        List<String> paths = request == null || request.paths() == null ? List.of() : request.paths();
        if (paths.isEmpty() || paths.size() > MAX_PATHS || !known.containsAll(paths)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose albums from this collection");
        }
        List<String> addPeople = bounded(request.addPeople());
        List<String> addTags = bounded(request.addTags());
        List<String> removePeople = bounded(request.removePeople());
        List<String> removeTags = bounded(request.removeTags());

        for (String path : paths) {
            labels.add(collectionId, path, PhotoLabelService.PERSON, addPeople, true);
            labels.add(collectionId, path, PhotoLabelService.TAG, addTags, true);
            labels.remove(collectionId, path, PhotoLabelService.PERSON, removePeople);
            labels.remove(collectionId, path, PhotoLabelService.TAG, removeTags);
        }
        return collection(collectionId);
    }

    private static List<String> bounded(List<String> values) {
        if (values == null) {
            return List.of();
        }
        if (values.size() > MAX_LABELS) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Too many names or tags at once");
        }
        return values;
    }

    /** A name the files mention that is no actor yet: create the actor, or drop the name. */
    public CollectionLabels resolveName(String collectionId, String name, boolean create) {
        root(collectionId);
        String label = PhotoLabelService.clean(name);
        String key = PhotoLabelService.key(label);
        List<PhotoLabel> matching = labels.of(collectionId).stream()
                .filter(l -> PhotoLabelService.PERSON.equals(l.getKind()) && l.getLabelKey().equals(key))
                .toList();
        if (matching.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Name not found");
        }
        if (create) {
            Person person = resolver.find(key).orElseGet(() -> {
                Person added = new Person();
                added.setName(matching.get(0).getLabel());
                added.setNormalizedName(key);
                return people.save(added);
            });
            labels.link(matching, person);
        } else {
            matching.forEach(l -> labels.remove(collectionId, l.getAlbumPath(), PhotoLabelService.PERSON,
                    List.of(l.getLabel())));
        }
        return collection(collectionId);
    }

    /** Actors named on an album that exists in a reachable collection. */
    public Set<String> actorIds() {
        Map<String, String> byName = new LinkedHashMap<>(resolver.aliasTargets());
        Set<String> known = new HashSet<>();
        people.findAll().forEach(p -> {
            byName.put(p.getNormalizedName(), p.getId());
            known.add(p.getId());
        });

        Set<String> out = new HashSet<>();
        for (PhotoService.Root root : photos.availableRoots()) {
            List<PhotoLabel> named = labels.of(root.collection().getId()).stream()
                    .filter(l -> PhotoLabelService.PERSON.equals(l.getKind()))
                    .toList();
            if (named.isEmpty()) {
                continue;
            }
            Set<String> present = new HashSet<>();
            albums(root).forEach(folder -> present.add(folder.path()));
            for (PhotoLabel label : named) {
                String id = label.getPersonId() != null && known.contains(label.getPersonId())
                        ? label.getPersonId() : byName.get(label.getLabelKey());
                if (id != null && present.contains(label.getAlbumPath())) {
                    out.add(id);
                }
            }
        }
        return out;
    }

    /** The albums an actor is on, across every reachable collection. */
    public List<PersonAlbum> albumsOf(String personId) {
        Person person = people.findById(personId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Actor not found"));
        List<PersonAlbum> out = new ArrayList<>();
        for (PhotoService.Root root : photos.availableRoots()) {
            String id = root.collection().getId();
            Set<String> paths = new HashSet<>();
            labels.of(id).stream()
                    .filter(l -> PhotoLabelService.PERSON.equals(l.getKind()))
                    .filter(l -> personId.equals(l.getPersonId())
                            || l.getLabelKey().equals(person.getNormalizedName()))
                    .forEach(l -> paths.add(l.getAlbumPath()));
            if (paths.isEmpty()) {
                continue;
            }
            for (PhotoSearchService.Folder folder : albums(root)) {
                if (paths.contains(folder.path()) && out.size() < MAX_PERSON_ALBUMS) {
                    out.add(new PersonAlbum(id, root.collection().getName(), folder.path(), folder.name(),
                            folder.photoNames().size(), cover(id, folder)));
                }
            }
        }
        return out;
    }

    private PhotoService.Root root(String collectionId) {
        return photos.availableRoots().stream()
                .filter(r -> r.collection().getId().equals(collectionId))
                .findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Collection not found"));
    }

    /** The folders that hold photos themselves. */
    private List<PhotoSearchService.Folder> albums(PhotoService.Root root) {
        return search.folders(root).stream().filter(f -> !f.photoNames().isEmpty()).toList();
    }

    private Map<String, List<PhotoLabel>> byAlbum(String collectionId) {
        Map<String, List<PhotoLabel>> out = new LinkedHashMap<>();
        labels.of(collectionId).stream()
                .sorted(Comparator.comparing(PhotoLabel::getLabelKey))
                .forEach(l -> out.computeIfAbsent(l.getAlbumPath(), k -> new ArrayList<>()).add(l));
        return out;
    }

    private static CoverDTO cover(String collectionId, PhotoSearchService.Folder folder) {
        return new CoverDTO(collectionId, folder.path(), PhotoService.encode(folder.photoNames().get(0)));
    }
}
