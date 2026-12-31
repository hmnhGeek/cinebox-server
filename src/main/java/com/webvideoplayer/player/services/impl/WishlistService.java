package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.auth.CurrentUser;
import com.webvideoplayer.player.dto.WishlistDtos.*;
import com.webvideoplayer.player.entities.Collection;
import com.webvideoplayer.player.entities.MediaItem;
import com.webvideoplayer.player.entities.MediaMetadata;
import com.webvideoplayer.player.entities.WishlistEntry;
import com.webvideoplayer.player.metadata.*;
import com.webvideoplayer.player.metadata.external.ProviderCatalog;
import com.webvideoplayer.player.repositories.MediaItemRepository;
import com.webvideoplayer.player.repositories.MediaMetadataRepository;
import com.webvideoplayer.player.repositories.WishlistEntryRepository;
import com.webvideoplayer.player.tmdb.TmdbClient;
import com.webvideoplayer.player.tmdb.TmdbException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import com.webvideoplayer.player.tmdb.TmdbMovie;
import java.util.stream.Collectors;
import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Each account's wishlist. It writes database rows and its own encrypted pictures, and never
 * touches a media file or folder. There is no surrounding transaction, so that a slow provider
 * holds no database connection.
 */
@Slf4j
@Service
public class WishlistService {

    private static final int MAX_ENTRIES = 1000;
    private static final int MAX_RESULTS = 8;
    private static final long MAX_PICTURE_BYTES = 15L * 1024 * 1024;
    private static final Duration SERVICES_FRESH = Duration.ofDays(3);

    private final WishlistEntryRepository entries;
    private final MediaItemRepository mediaItems;
    private final MediaMetadataRepository metadata;
    private final CollectionService collections;
    private final CurrentUser currentUser;
    private final WishlistMemory memory;
    private final WishlistPictures pictures;
    private final ProviderRegistry providers;
    private final ProviderCatalog catalog;
    private final TmdbClient tmdb;
    private final TmdbSettingsService tmdbSettings;
    private final String region;

    /** The last search of each account, so a client can only pick from what it was offered. */
    private final Map<String, Search> searches = new ConcurrentHashMap<>();

    private record Found(MetadataProvider provider, SearchResult result) {
    }

    private record Search(String token, List<Found> found, Map<Integer, byte[]> posters) {
    }

    public WishlistService(WishlistEntryRepository entries, MediaItemRepository mediaItems,
                           MediaMetadataRepository metadata, CollectionService collections, CurrentUser currentUser, WishlistMemory memory,
                           WishlistPictures pictures, ProviderRegistry providers, ProviderCatalog catalog,
                           TmdbClient tmdb, TmdbSettingsService tmdbSettings,
                           @Value("${cinebox.wishlist.region:IN}") String region) {
        this.entries = entries;
        this.mediaItems = mediaItems;
        this.metadata = metadata;
        this.collections = collections;
        this.currentUser = currentUser;
        this.memory = memory;
        this.pictures = pictures;
        this.providers = providers;
        this.catalog = catalog;
        this.tmdb = tmdb;
        this.tmdbSettings = tmdbSettings;
        this.region = region.trim().toUpperCase(Locale.ROOT);
    }

    /* ---------------- reading ---------------- */

    public Page list() {
        List<WishlistEntry> mine = entries.findByOwnerIdOrderByCreatedAtDesc(currentUser.id());
        Library library = library();
        List<Entry> shown = new ArrayList<>();
        List<Arrival> arrived = new ArrayList<>();
        for (WishlistEntry entry : mine) {
            MediaItem item = entry.getLibraryItemId() == null ? null
                    : mediaItems.findById(entry.getLibraryItemId()).orElse(null);
            MediaItem visible = item == null ? null : library.items.get(item.getId());
            if (visible != null) {
                Integer stars = entry.getHalfStars();
                String watched = entry.getWatchedOn();
                memory.remember(entry, visible);
                if (!Objects.equals(stars, entry.getHalfStars()) || !Objects.equals(watched, entry.getWatchedOn())) {
                    entries.save(entry);
                }
            }
            if (entry.getGotAt() == null) {
                library.items.values().stream()
                        .filter(candidate -> !candidate.getId().equals(entry.getDismissedItemId()))
                        .filter(candidate -> memory.sameFilm(entry, candidate))
                        .findFirst()
                        .ifPresent(match -> arrived.add(new Arrival(entry.getId(), entry.getTitle(),
                                library.names.get(match.getId()), match.getId())));
            }
            shown.add(toDto(entry, item, visible));
        }
        return new Page(shown, arrived, region);
    }

    /** One entry, with where to watch it checked again when that is old. */
    public Entry get(String id) {
        WishlistEntry entry = require(id);
        if (entry.getGotAt() == null && (entry.getServicesCheckedAt() == null
                || entry.getServicesCheckedAt().isBefore(Instant.now().minus(SERVICES_FRESH)))) {
            checkServices(entry);
        }
        restorePictures(entry);
        return toDto(entry);
    }

    public ProfileImageCipher.Decrypted picture(String id, String slot) {
        return pictures.read(require(id).getId(), slot);
    }

    /* ---------------- searching and adding ---------------- */

    public Matches search(Query query) {
        String wanted = text(query.title(), 200, "title");
        String actor = text(query.actor(), 100, "actor");
        String director = text(query.director(), 100, "director");
        String language = text(query.language(), 5, "language");
        Integer year = year(query.year());
        if (wanted == null && actor == null && director == null) {
            throw bad("Type a title, an actor or a director to search for.");
        }
        // Only TMDB can be asked about people and languages.
        boolean tmdbOnly = actor != null || director != null || language != null;
        List<MetadataProvider> sources = new ArrayList<>();
        providers.find(ProviderRegistry.BUILT_IN).ifPresent(sources::add);
        List<String> problems = new ArrayList<>();
        // Providers someone added are programs on this computer, so only an administrator runs them.
        if (currentUser.isAdmin()) {
            List<MetadataProvider> added = new ArrayList<>();
            catalog.installed().forEach(installed -> catalog.provider(installed.id()).ifPresent(added::add));
            if (!tmdbOnly) {
                sources.addAll(added);
            } else if (!added.isEmpty()) {
                problems.add("Only TMDB can filter by actor, director or language.");
            }
        }
        List<Found> found = new ArrayList<>();
        for (MetadataProvider source : sources) {
            if (source.notReadyReason().isPresent()) {
                problems.add(source.name() + ": " + source.notReadyReason().get());
                continue;
            }
            try {
                List<SearchResult> results = tmdbOnly
                        ? filtered(wanted, year, actor, director, language, problems)
                        : source.search(SearchQuery.of(wanted, year, wanted));
                results.stream()
                        .filter(result -> year == null || result.year() == null || year.equals(result.year()))
                        .limit(MAX_RESULTS)
                        .forEach(result -> found.add(new Found(source, result)));
            } catch (RuntimeException ex) {
                log.warn("Wishlist search failed for {}: {}", source.id(), ex.getClass().getSimpleName());
                problems.add(source.name() + " could not be searched just now.");
            }
        }
        Search search = new Search(UUID.randomUUID().toString(), found, new ConcurrentHashMap<>());
        searches.put(currentUser.id(), search);
        List<Match> results = new ArrayList<>();
        for (int i = 0; i < found.size(); i++) {
            Found f = found.get(i);
            results.add(new Match(i, f.result().title(), f.result().year(), f.result().overview(),
                    f.provider().name(), f.result().poster() != null,
                    entries.existsByOwnerIdAndProviderIdAndProviderItemId(
                            currentUser.id(), f.provider().id(), f.result().id())));
        }
        return new Matches(search.token(), results, problems);
    }

    public byte[] matchPicture(String token, int index) {
        Search search = searchOf(token);
        Found found = at(search, index);
        byte[] bytes = search.posters().computeIfAbsent(index, i ->
                download(found.provider(), found.result().poster(), MetadataProvider.ImageKind.POSTER));
        if (bytes == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Picture not found");
        }
        return bytes;
    }

    public Entry add(String token, int index, String link) {
        String saved = webAddress(link);
        Found found = at(searchOf(token), index);
        String owner = currentUser.id();
        String providerId = found.provider().id();
        if (entries.existsByOwnerIdAndProviderIdAndProviderItemId(owner, providerId, found.result().id())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "That film is already on your wishlist.");
        }
        requireRoom();
        MovieDetails details;
        try {
            details = found.provider().details(found.result().id());
        } catch (RuntimeException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                    "The details could not be read. Try again in a moment.");
        }
        WishlistEntry entry = new WishlistEntry();
        entry.setOwnerId(owner);
        entry.setTitle(cut(details.title(), 200));
        entry.setYear(details.year() != null ? details.year() : found.result().year());
        entry.setProviderId(providerId);
        entry.setProviderItemId(found.result().id());
        entry.setPlot(cut(details.plot(), 4000));
        entry.setGenres(cut(String.join(", ", orNone(details.genres())), 300));
        entry.setDirector(cut(String.join(", ", orNone(details.directors())), 200));
        entry.setRuntimeMinutes(details.runtimeMinutes());
        entry.setLink(saved);
        entries.save(entry);
        keep(entry, WishlistPictures.POSTER,
                download(found.provider(), details.poster(), MetadataProvider.ImageKind.POSTER));
        keep(entry, WishlistPictures.BACKDROP,
                download(found.provider(), details.backdrop(), MetadataProvider.ImageKind.BACKDROP));
        checkServices(entry);
        return toDto(entry);
    }

    public Entry addByHand(String title, String year, String link, String note,
                           MultipartFile poster, MultipartFile backdrop) {
        String name = text(title, 200, "title");
        if (name == null) {
            throw bad("A title is needed.");
        }
        requireRoom();
        WishlistEntry entry = new WishlistEntry();
        entry.setOwnerId(currentUser.id());
        entry.setTitle(name);
        entry.setYear(year(year));
        entry.setLink(webAddress(link));
        entry.setNote(text(note, 300, "note"));
        byte[] posterBytes = upload(poster);
        byte[] backdropBytes = upload(backdrop);
        entries.save(entry);
        try {
            if (posterBytes != null) {
                pictures.store(entry.getId(), WishlistPictures.POSTER, posterBytes);
            }
            if (backdropBytes != null) {
                pictures.store(entry.getId(), WishlistPictures.BACKDROP, backdropBytes);
            }
        } catch (ResponseStatusException ex) {
            // Nothing half-added: the person still has the form, and can try again.
            entries.delete(entry);
            pictures.remove(entry.getId());
            throw ex;
        }
        return toDto(entry);
    }

    /* ---------------- changing ---------------- */

    public Entry update(String id, String link, String note) {
        WishlistEntry entry = require(id);
        entry.setLink(webAddress(link));
        entry.setNote(text(note, 300, "note"));
        return toDto(entries.save(entry));
    }

    /** Moves an entry to History, tied to the library film when one matches. */
    public Entry got(String id, String mediaItemId) {
        WishlistEntry entry = require(id);
        // Without a film the person has said they have it elsewhere, so none is guessed.
        MediaItem match = mediaItemId == null ? null : library().items.get(mediaItemId);
        if (mediaItemId != null && match == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "That film is not in your library.");
        }
        if (match != null) {
            memory.link(entry, match.getId());
            memory.remember(entry, match);
        } else if (entry.getGotAt() == null) {
            entry.setGotAt(Instant.now());
        }
        return toDto(entries.save(entry));
    }

    /** Films to mark this entry with: those matching its title and year, or those matching what was typed. */
    public List<Owned> owned(String id, String query) {
        WishlistEntry entry = require(id);
        String typed = WishlistMemory.plain(query);
        Library library = library();
        return library.items.values().stream()
                .filter(item -> typed.isEmpty()
                        ? memory.sameFilm(entry, item)
                        : WishlistMemory.plain(item.getTitle()).contains(typed))
                .limit(8)
                .map(item -> new Owned(item.getId(), item.getTitle(),
                        metadata.findByMediaItem_Id(item.getId()).map(MediaMetadata::getYear).orElse(null),
                        library.names.get(item.getId())))
                .toList();
    }

    public Entry wantAgain(String id) {
        WishlistEntry entry = require(id);
        entry.setGotAt(null);
        if (entry.getLibraryItemId() != null) {
            entry.setDismissedItemId(entry.getLibraryItemId());
            entry.setLibraryItemId(null);
        }
        return toDto(entries.save(entry));
    }

    /** "Keep on list": that library film is not offered for this entry again. */
    public void dismiss(String id, String mediaItemId) {
        WishlistEntry entry = require(id);
        entry.setDismissedItemId(text(mediaItemId, 36, "film"));
        entries.save(entry);
    }

    public void remove(String id) {
        WishlistEntry entry = require(id);
        pictures.remove(entry.getId());
        entries.delete(entry);
    }

    /* ---------------- helpers ---------------- */

    /** A TMDB search narrowed by people and language. */
    private List<SearchResult> filtered(String title, Integer year, String actor, String director,
                                        String language, List<String> problems) {
        String key = tmdbSettings.getApiKey().orElseThrow();
        List<TmdbMovie.Summary> films = null;
        String[] people = {actor, director};
        for (int i = 0; i < people.length; i++) {
            if (people[i] == null) {
                continue;
            }
            Optional<Long> person = tmdb.findPerson(key, people[i]);
            if (person.isEmpty()) {
                problems.add("TMDB knows no one called " + people[i] + ".");
                return List.of();
            }
            List<TmdbMovie.Summary> theirs = tmdb.filmsOf(key, person.get(), i == 1);
            if (films == null) {
                films = theirs;
            } else {
                Set<Long> shared = theirs.stream().map(TmdbMovie.Summary::id).collect(Collectors.toSet());
                films = films.stream().filter(film -> shared.contains(film.id())).toList();
            }
        }
        String typed = WishlistMemory.plain(title);
        if (films == null) {
            films = tmdb.search(key, title, year);
        } else if (!typed.isEmpty()) {
            films = films.stream().filter(film -> WishlistMemory.plain(film.title()).contains(typed)).toList();
        }
        return films.stream()
                .filter(film -> language == null || language.equalsIgnoreCase(film.originalLanguage()))
                .map(film -> new SearchResult(Long.toString(film.id()), film.title(), null,
                        film.year(), film.overview(), film.posterPath()))
                .toList();
    }

    private record Library(Map<String, MediaItem> items, Map<String, String> names) {
    }

    /** The films this viewer may see now. */
    private Library library() {
        Map<String, MediaItem> items = new LinkedHashMap<>();
        Map<String, String> names = new HashMap<>();
        for (Collection collection : collections.getMovieCollections()) {
            for (MediaItem item : mediaItems.findByCollection_IdOrderByTitleAsc(collection.getId())) {
                items.put(item.getId(), item);
                names.put(item.getId(), collection.getTitle());
            }
        }
        return new Library(items, names);
    }

    private Entry toDto(WishlistEntry entry) {
        MediaItem item = entry.getLibraryItemId() == null ? null
                : mediaItems.findById(entry.getLibraryItemId()).orElse(null);
        return toDto(entry, item, item == null ? null : library().items.get(item.getId()));
    }

    private Entry toDto(WishlistEntry entry, MediaItem item, MediaItem visible) {
        String base = "/api/v1/wishlist/" + entry.getId();
        List<WatchOption> services = entry.getServices() == null ? List.of() : entry.getServices().lines()
                .map(line -> line.split("\\|", 2))
                .filter(parts -> parts.length == 2)
                .map(parts -> new WatchOption(parts[0], parts[1]))
                .toList();
        return new Entry(entry.getId(), entry.getTitle(), entry.getYear(), entry.getPlot(), entry.getGenres(),
                entry.getDirector(), entry.getRuntimeMinutes(), entry.getNote(), entry.getLink(), services,
                entry.getGotAt() != null,
                visible != null,
                entry.getLibraryItemId() != null && item == null,
                visible == null ? null : visible.getCollection().getId(),
                visible == null ? null : visible.getId(),
                entry.getHalfStars(), entry.getWatchedOn(), day(entry.getGotAt()),
                entry.getProviderId() == null, entry.getServicesCheckedAt() != null, day(entry.getCreatedAt()),
                pictures.has(entry.getId(), WishlistPictures.POSTER) ? base + "/poster" : null,
                pictures.has(entry.getId(), WishlistPictures.BACKDROP) ? base + "/backdrop" : null);
    }

    private static String day(Instant when) {
        return when == null ? null : LocalDate.ofInstant(when, ZoneId.systemDefault()).toString();
    }

    private WishlistEntry require(String id) {
        return entries.findByIdAndOwnerId(id, currentUser.id())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Not on your wishlist."));
    }

    private void requireRoom() {
        if (entries.findByOwnerIdOrderByCreatedAtDesc(currentUser.id()).size() >= MAX_ENTRIES) {
            throw bad("Your wishlist is full. Remove some films first.");
        }
    }

    private Search searchOf(String token) {
        Search search = searches.get(currentUser.id());
        if (search == null || !search.token().equals(token)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Search again: those results have expired.");
        }
        return search;
    }

    private static Found at(Search search, int index) {
        if (index < 0 || index >= search.found().size()) {
            throw bad("Choose one of the results.");
        }
        return search.found().get(index);
    }

    private static byte[] download(MetadataProvider provider, String reference, MetadataProvider.ImageKind kind) {
        if (reference == null) {
            return null;
        }
        try {
            return provider.image(reference, kind);
        } catch (RuntimeException ex) {
            return null;
        }
    }

    /** Fetches pictures that could not be saved when the film was added. */
    private void restorePictures(WishlistEntry entry) {
        if (entry.getProviderId() == null || pictures.has(entry.getId(), WishlistPictures.POSTER)) {
            return;
        }
        providers.find(entry.getProviderId())
                .filter(provider -> provider.notReadyReason().isEmpty())
                .ifPresent(provider -> {
                    MovieDetails details;
                    try {
                        details = provider.details(entry.getProviderItemId());
                    } catch (RuntimeException ex) {
                        return;
                    }
                    keep(entry, WishlistPictures.POSTER,
                            download(provider, details.poster(), MetadataProvider.ImageKind.POSTER));
                    keep(entry, WishlistPictures.BACKDROP,
                            download(provider, details.backdrop(), MetadataProvider.ImageKind.BACKDROP));
                });
    }

    /** A picture is an extra: without it the film is still added. */
    private void keep(WishlistEntry entry, String slot, byte[] picture) {
        if (picture == null) {
            return;
        }
        try {
            pictures.store(entry.getId(), slot, picture);
        } catch (ResponseStatusException ex) {
            log.warn("A wishlist picture could not be kept: {}", ex.getStatusCode());
        }
    }

    private void checkServices(WishlistEntry entry) {
        if (!ProviderRegistry.BUILT_IN.equals(entry.getProviderId())) {
            return;
        }
        Optional<String> key = tmdbSettings.getApiKey();
        if (key.isEmpty()) {
            return;
        }
        try {
            List<String> found = tmdb.watchServices(key.get(), Long.parseLong(entry.getProviderItemId()), region);
            entry.setServices(cut(String.join("\n", found), 2000));
            entry.setServicesCheckedAt(Instant.now());
            entries.save(entry);
        } catch (TmdbException | NumberFormatException ex) {
            // Kept as it was; it is asked again the next time the film is opened.
        }
    }

    private static List<String> orNone(List<String> list) {
        return list == null ? List.of() : list;
    }

    private static byte[] upload(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            return null;
        }
        if (file.getSize() > MAX_PICTURE_BYTES) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "Pictures must be 15 MB or smaller.");
        }
        try {
            byte[] bytes = file.getBytes();
            if (PersonProfileStorageService.pictureType(bytes).isEmpty()) {
                throw bad("Choose a JPEG, PNG, GIF or WebP picture.");
            }
            return bytes;
        } catch (IOException ex) {
            throw bad("That picture could not be read.");
        }
    }

    private static Integer year(String entered) {
        String value = entered == null ? "" : entered.trim();
        if (value.isEmpty()) {
            return null;
        }
        if (!value.matches("(18|19|20)\\d{2}")) {
            throw bad("Enter the year as four digits.");
        }
        return Integer.valueOf(value);
    }

    /** Only ordinary web addresses, so a saved link can never run anything. */
    static String webAddress(String entered) {
        String value = text(entered, 1000, "link");
        if (value == null) {
            return null;
        }
        try {
            URI uri = URI.create(value);
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            if ((scheme.equals("http") || scheme.equals("https")) && uri.getHost() != null) {
                return value;
            }
        } catch (IllegalArgumentException ex) {
            // Falls through to the message below.
        }
        throw bad("Enter a full web address, starting with http:// or https://.");
    }

    private static String text(String value, int max, String what) {
        if (value == null || value.isBlank()) {
            return null;
        }
        if (value.trim().length() > max) {
            throw bad("That " + what + " is too long.");
        }
        return value.trim();
    }

    private static String cut(String value, int max) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.length() > max ? value.substring(0, max) : value;
    }

    private static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
