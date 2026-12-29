package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.dto.ActorDTO;
import com.webvideoplayer.player.dto.AssistantDtos.ImportCandidate;
import com.webvideoplayer.player.dto.FindDetailsDtos.Applied;
import com.webvideoplayer.player.dto.FindDetailsDtos.ApplyRequest;
import com.webvideoplayer.player.dto.FindDetailsDtos.Matches;
import com.webvideoplayer.player.dto.FindDetailsDtos.Picture;
import com.webvideoplayer.player.dto.FindDetailsDtos.Preview;
import com.webvideoplayer.player.dto.FindDetailsDtos.Row;
import com.webvideoplayer.player.dto.GenreDTO;
import com.webvideoplayer.player.dto.NfoSyncStatusDTO;
import com.webvideoplayer.player.dto.PersonDTO;
import com.webvideoplayer.player.dto.StudioDTO;
import com.webvideoplayer.player.dto.TagDTO;
import com.webvideoplayer.player.dto.VideoMetadata;
import com.webvideoplayer.player.entities.MediaItem;
import com.webvideoplayer.player.metadata.ExtraDetail;
import com.webvideoplayer.player.metadata.MetadataProvider;
import com.webvideoplayer.player.metadata.MetadataProvider.ImageKind;
import com.webvideoplayer.player.metadata.MetadataProviderException;
import com.webvideoplayer.player.metadata.MovieDetails;
import com.webvideoplayer.player.metadata.ProviderRegistry;
import com.webvideoplayer.player.metadata.SearchQuery;
import com.webvideoplayer.player.metadata.SearchResult;
import com.webvideoplayer.player.repositories.MediaItemRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Finds details for a film already in the library: search, preview, then apply exactly
 * what was previewed.
 *
 * <p>The video and its folder are never moved or renamed. A picture or NFO file that is
 * changed is first kept beside the new one, under a ".previous-" name.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FindDetailsService {

    private static final Duration TTL = Duration.ofMinutes(20);
    private static final int MAX_PENDING = 8;
    private static final int MAX_CANDIDATES = 8;

    /* The backdrop is the picture CineBox shows, saved as "thumbnail". */
    private static final List<String> PICTURES = List.of("thumbnail", "poster");

    private final ProviderRegistry providers;
    private final CollectionService collectionService;
    private final MediaItemRepository mediaItemRepository;
    private final MediaMetadataManagementService metadataService;
    private final NfoSyncService nfoSyncService;
    private final NfoFileService nfoFileService;

    private record Pending(
            String mediaItemId,
            String providerId,
            Map<String, String> candidatePictures,
            /* Set once a match has been previewed. */
            MovieDetails movie,
            Map<String, byte[]> pictures,
            /* What the film looked like when previewed. */
            String seen,
            Instant expiresAt
    ) {
    }

    private final Map<String, Pending> pending = new ConcurrentHashMap<>();

    /* One film's files are not changed by two people at once. */
    private final Object applying = new Object();

    public Matches search(String mediaItemId, String providerId, SearchQuery filters,
                          String title, Integer year) {
        Path video = video(mediaItemId);
        MetadataProvider provider = provider(providerId);
        String fileName = video.getFileName().toString();
        String wanted = title == null || title.isBlank()
                ? MovieImportService.guessTitle(fileName)
                : title.trim();

        List<SearchResult> found;

        try {
            SearchQuery query = filters == null
                    ? SearchQuery.of(wanted, year, fileName)
                    : filters.forFile(wanted, year, fileName);
            found = provider.search(query);

            if (found.isEmpty() && year != null) {
                found = provider.search(query.withoutYear());
            }
        } catch (MetadataProviderException e) {
            return new Matches(null, e.getMessage(), List.of());
        }

        List<SearchResult> top = found.stream().limit(MAX_CANDIDATES).toList();

        if (top.isEmpty()) {
            return new Matches(null, provider.name() + " has no movie matching \"" + wanted
                    + "\". Try the exact title, and the year.", List.of());
        }

        String token = keep(new Pending(mediaItemId, provider.id(),
                top.stream().filter(match -> match.poster() != null)
                        .collect(Collectors.toMap(SearchResult::id, SearchResult::poster,
                                (first, second) -> first)),
                null, Map.of(), null, Instant.now().plus(TTL)),
                top.stream().map(SearchResult::id).toList());

        return new Matches(token, "Matches from " + provider.name() + ".", top.stream()
                .map(match -> new ImportCandidate(match.id(), match.title(), match.year(),
                        match.overview(), match.poster() != null))
                .toList());
    }

    public Preview preview(String mediaItemId, String token, String candidateId) {
        Pending plan = plan(mediaItemId, token);

        if (!offered.getOrDefault(token, List.of()).contains(candidateId)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "That wasn't one of the matches.");
        }

        MetadataProvider provider = provider(plan.providerId());
        MovieDetails movie;

        try {
            movie = provider.details(candidateId);
        } catch (MetadataProviderException e) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, e.getMessage());
        }

        Map<String, byte[]> pictures = new LinkedHashMap<>();
        byte[] backdrop = provider.image(movie.backdrop(), ImageKind.BACKDROP);
        byte[] poster = provider.image(movie.poster(), ImageKind.POSTER);
        // "thumbnail" is the picture CineBox shows, so a poster stands in for a missing backdrop.
        put(pictures, "thumbnail", backdrop != null ? backdrop : poster);
        put(pictures, "poster", poster);

        Path folder = video(mediaItemId).getParent();
        VideoMetadata current = metadataService.getMetadata(mediaItemId);

        pending.put(token, new Pending(mediaItemId, plan.providerId(), plan.candidatePictures(),
                movie, pictures, stamp(current, folder), Instant.now().plus(TTL)));

        List<Picture> offers = pictures.keySet().stream()
                .map(key -> {
                    boolean has = !existing(folder, key).isEmpty();
                    return new Picture(key, key.equals("poster") ? "Poster" : "Main picture",
                            has, !has);
                })
                .toList();

        return new Preview(token, movie.title(), rows(current, folder, movie), offers);
    }

    /** A match's picture, or the current or found picture of the preview. */
    public byte[] picture(String mediaItemId, String token, String candidateId,
                          String kind, boolean current) {
        Pending plan = plan(mediaItemId, token);
        byte[] bytes = null;

        if (candidateId != null) {
            String reference = plan.candidatePictures().get(candidateId);
            bytes = reference == null ? null
                    : provider(plan.providerId()).image(reference, ImageKind.POSTER);
        } else if (kind != null && PICTURES.contains(kind)) {
            bytes = current
                    ? existing(video(mediaItemId).getParent(), kind).stream()
                    .findFirst().map(FindDetailsService::read).orElse(null)
                    : plan.pictures().get(kind);
        }

        if (bytes == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Picture not found");
        }
        return bytes;
    }

    public Applied apply(String mediaItemId, ApplyRequest request) {
        synchronized (applying) {
            Pending plan = plan(mediaItemId, request.token());

            if (plan.movie() == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Preview a match first.");
            }

            Path folder = video(mediaItemId).getParent();
            VideoMetadata current = metadataService.getMetadata(mediaItemId);

            if (!stamp(current, folder).equals(plan.seen())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "This film changed while you were looking. Preview the match again.");
            }

            List<String> take = request.take() == null ? List.of() : request.take();
            Map<String, String> lists = request.lists() == null ? Map.of() : request.lists();
            MovieDetails movie = plan.movie();
            List<String> notes = new ArrayList<>();
            String stamp = LocalDateTime.now()
                    .format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS"));

            // The NFO as it was, kept before anything rewrites it.
            try {
                nfoFileService.keepCopy(folder, stamp);
            } catch (IOException e) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "CineBox couldn't keep a copy of the NFO file, so nothing was changed.");
            }

            VideoMetadata merged = merge(current, movie, take, lists);
            metadataService.applyFound(mediaItemId, merged);

            NfoSyncStatusDTO nfo = nfoSyncService.synchronize(mediaItemId);

            if ("SYNCED".equals(nfo.getStatus())) {
                try {
                    nfoFileService.addFacts(folder, plan.providerId(), movie,
                            take.contains("tagline"), take.contains("rating"),
                            lists.containsKey("extra") ? merged.getExtra() : null);
                } catch (IOException e) {
                    log.warn("Could not add provider details to the NFO: {}", e.toString());
                    notes.add("Some details couldn't be written to the NFO file.");
                }
            } else {
                notes.add("The NFO file couldn't be written; you can retry from Edit Metadata.");
            }

            for (String key : PICTURES) {
                byte[] bytes = plan.pictures().get(key);

                if (take.contains(key) && bytes != null && !replace(folder, key, bytes, stamp)) {
                    notes.add("The " + (key.equals("poster") ? "poster" : "main picture")
                            + " couldn't be saved.");
                }
            }

            pending.remove(request.token());
            offered.remove(request.token());

            String message = "Details updated." + notes.stream()
                    .map(note -> " " + note).collect(Collectors.joining());

            return new Applied(message, metadataService.getMetadata(mediaItemId));
        }
    }

    /* ---------------------------------------------------------------
     * What can change
     * ------------------------------------------------------------- */

    private record Field(String key, String label, Function<VideoMetadata, Object> current,
                         Function<MovieDetails, Object> found) {
    }

    private static final List<Field> VALUES = List.of(
            new Field("title", "Title", VideoMetadata::getTitle, MovieDetails::title),
            new Field("originalTitle", "Original title",
                    VideoMetadata::getOriginalTitle, MovieDetails::originalTitle),
            new Field("sortTitle", "Sort title",
                    VideoMetadata::getSortTitle, MovieDetails::sortTitle),
            new Field("year", "Year", VideoMetadata::getYear, MovieDetails::year),
            new Field("plot", "Plot", VideoMetadata::getPlot, MovieDetails::plot),
            new Field("outline", "Outline", VideoMetadata::getOutline, MovieDetails::outline),
            new Field("premiered", "Premiered",
                    VideoMetadata::getPremiered, MovieDetails::premiered),
            new Field("releaseDate", "Release date",
                    VideoMetadata::getReleaseDate, MovieDetails::releaseDate),
            new Field("runtime", "Runtime (minutes)",
                    VideoMetadata::getRuntime, MovieDetails::runtimeMinutes),
            new Field("country", "Country", VideoMetadata::getCountry, MovieDetails::country),
            new Field("originalCountry", "Original country",
                    VideoMetadata::getOriginalCountry, MovieDetails::originalCountry),
            new Field("language", "Language", VideoMetadata::getLanguage, MovieDetails::language),
            new Field("mpaa", "Certificate", VideoMetadata::getMpaa, MovieDetails::mpaa),
            new Field("website", "Website", VideoMetadata::getWebsite, MovieDetails::website)
    );

    private List<Row> rows(VideoMetadata current, Path folder, MovieDetails movie) {
        List<Row> rows = new ArrayList<>();

        for (Field field : VALUES) {
            row(rows, field.key(), field.label(), false,
                    text(field.current().apply(current)), text(field.found().apply(movie)));
        }

        row(rows, "tagline", "Tagline", false,
                text(nfoFileService.readFact(folder, "tagline")), text(movie.tagline()));
        row(rows, "rating", "Rating", false,
                text(nfoFileService.readFact(folder, "rating")), text(movie.rating()));

        row(rows, "genres", "Genres", true, names(current.getGenres(), GenreDTO::getName),
                movie.genres());
        row(rows, "studios", "Studios", true, names(current.getStudios(), StudioDTO::getName),
                movie.studios());
        row(rows, "directors", "Directors", true,
                names(current.getDirectors(), PersonDTO::getName), movie.directors());
        row(rows, "writers", "Writers", true,
                names(current.getWriters(), PersonDTO::getName), movie.writers());
        row(rows, "actors", "Cast", true, names(current.getActors(), ActorDTO::getName),
                movie.actors().stream().map(MovieDetails.Actor::name).toList());
        row(rows, "tags", "Tags", true, names(current.getTags(), TagDTO::getName), movie.tags());
        row(rows, "extra", "More details", true,
                names(current.getExtra(), d -> d.label() + ": " + d.value()),
                names(movie.extra(), d -> d.label() + ": " + d.value()));

        return rows;
    }

    /* Nothing found never clears a value, and what is already the same is not offered. */
    private static void row(List<Row> rows, String key, String label, boolean list,
                            List<String> current, List<String> found) {
        // A list in another order is the same list.
        boolean same = list
                ? found.stream().sorted(String.CASE_INSENSITIVE_ORDER).toList()
                .equals(current.stream().sorted(String.CASE_INSENSITIVE_ORDER).toList())
                : found.equals(current);

        if (!found.isEmpty() && !same) {
            rows.add(new Row(key, label, list, current, found, current.isEmpty()));
        }
    }

    private static List<String> text(Object value) {
        String text = value == null ? "" : value.toString().trim();
        return text.isEmpty() ? List.of() : List.of(text);
    }

    private static <T> List<String> names(List<T> values, Function<T, String> name) {
        return values == null ? List.of()
                : values.stream().map(name).filter(Objects::nonNull).toList();
    }

    private VideoMetadata merge(VideoMetadata m, MovieDetails f,
                                List<String> take, Map<String, String> lists) {
        if (take.contains("title") && f.title() != null) m.setTitle(f.title());
        if (take.contains("originalTitle") && f.originalTitle() != null) m.setOriginalTitle(f.originalTitle());
        if (take.contains("sortTitle") && f.sortTitle() != null) m.setSortTitle(f.sortTitle());
        if (take.contains("year") && f.year() != null) m.setYear(f.year());
        if (take.contains("plot") && f.plot() != null) m.setPlot(f.plot());
        if (take.contains("outline") && f.outline() != null) m.setOutline(f.outline());
        if (take.contains("premiered") && f.premiered() != null) m.setPremiered(f.premiered());
        if (take.contains("releaseDate") && f.releaseDate() != null) m.setReleaseDate(f.releaseDate());
        if (take.contains("runtime") && f.runtimeMinutes() != null) m.setRuntime(f.runtimeMinutes());
        if (take.contains("country") && f.country() != null) m.setCountry(f.country());
        if (take.contains("originalCountry") && f.originalCountry() != null) m.setOriginalCountry(f.originalCountry());
        if (take.contains("language") && f.language() != null) m.setLanguage(f.language());
        if (take.contains("mpaa") && f.mpaa() != null) m.setMpaa(f.mpaa());
        if (take.contains("website") && f.website() != null) m.setWebsite(f.website());

        m.setGenres(combine(lists.get("genres"), m.getGenres(), f.genres().stream()
                .map(n -> GenreDTO.builder().name(n).build()).toList(), GenreDTO::getName));
        // The single studio is part of the list; left set, it would survive a replace.
        m.setStudio(null);
        m.setStudios(combine(lists.get("studios"), m.getStudios(), f.studios().stream()
                .map(n -> StudioDTO.builder().name(n).build()).toList(), StudioDTO::getName));
        m.setDirectors(combine(lists.get("directors"), m.getDirectors(), f.directors().stream()
                .map(n -> PersonDTO.builder().name(n).build()).toList(), PersonDTO::getName));
        m.setWriters(combine(lists.get("writers"), m.getWriters(), f.writers().stream()
                .map(n -> PersonDTO.builder().name(n).build()).toList(), PersonDTO::getName));
        m.setActors(combine(lists.get("actors"), m.getActors(), f.actors().stream()
                .map(a -> ActorDTO.builder().name(a.name()).role(a.role()).build()).toList(),
                ActorDTO::getName));
        m.setTags(combine(lists.get("tags"), m.getTags(), f.tags().stream()
                .map(n -> TagDTO.builder().name(n).build()).toList(), TagDTO::getName));
        m.setExtra(combine(lists.get("extra"), m.getExtra(), f.extra(), ExtraDetail::label));

        return m;
    }

    /* "replace" and "add" change a list; anything else keeps it. */
    private static <T> List<T> combine(String mode, List<T> current, List<T> found,
                                       Function<T, String> name) {
        List<T> mine = current == null ? List.of() : current;

        if (found.isEmpty() || !("add".equals(mode) || "replace".equals(mode))) {
            return mine;
        }
        if ("replace".equals(mode)) {
            return found;
        }

        Map<String, T> all = new LinkedHashMap<>();
        Stream.concat(mine.stream(), found.stream()).forEach(value ->
                all.putIfAbsent(name.apply(value).toLowerCase(Locale.ROOT), value));
        return List.copyOf(all.values());
    }

    /* ---------------------------------------------------------------
     * Pictures
     * ------------------------------------------------------------- */

    /* Every file CineBox would read as this picture: "poster.jpg", "poster.png". */
    private static List<Path> existing(Path folder, String name) {
        try (Stream<Path> files = Files.list(folder)) {
            return files
                    .filter(Files::isRegularFile)
                    .filter(file -> {
                        String base = file.getFileName().toString();
                        int dot = base.lastIndexOf('.');
                        return dot > 0 && base.substring(0, dot).equalsIgnoreCase(name);
                    })
                    .sorted()
                    .toList();
        } catch (IOException e) {
            return List.of();
        }
    }

    /* The old picture is renamed, never overwritten or deleted. */
    private boolean replace(Path folder, String name, byte[] bytes, String stamp) {
        String extension = (bytes[0] & 0xFF) == 0x89 ? ".png" : ".jpg";
        Map<Path, Path> renamed = new LinkedHashMap<>();

        try {
            for (Path old : existing(folder, name)) {
                String file = old.getFileName().toString();
                Path aside = folder.resolve(name + ".previous-" + stamp
                        + file.substring(file.lastIndexOf('.')));
                // Without REPLACE_EXISTING a move never overwrites.
                Files.move(old, aside);
                renamed.put(aside, old);
            }
            Files.write(folder.resolve(name + extension), bytes, StandardOpenOption.CREATE_NEW);
            return true;
        } catch (IOException e) {
            log.warn("Could not replace a picture: {}", e.toString());
            renamed.forEach((aside, old) -> {
                try {
                    if (!Files.exists(old)) {
                        Files.move(aside, old);
                    }
                } catch (IOException ignored) {
                    // It stays under its ".previous-" name.
                }
            });
            return false;
        }
    }

    private static byte[] read(Path file) {
        try {
            return Files.size(file) > 25 * 1024 * 1024 ? null : Files.readAllBytes(file);
        } catch (IOException e) {
            return null;
        }
    }

    private static void put(Map<String, byte[]> pictures, String key, byte[] bytes) {
        if (bytes != null && bytes.length > 0) {
            pictures.put(key, bytes);
        }
    }

    /* ---------------------------------------------------------------
     * Helpers
     * ------------------------------------------------------------- */

    /* The film's video, only where its folder is its own. */
    private Path video(String mediaItemId) {
        MediaItem item = mediaItemRepository.findById(mediaItemId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "Film not found"));

        boolean available = collectionService.getMovieCollections().stream()
                .anyMatch(c -> c.getId().equals(item.getCollection().getId()));

        if (!available) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Details can be found only for films in an available movie collection.");
        }

        Path root = Path.of(item.getCollection().getFolder()).toAbsolutePath().normalize();
        Path video = root.resolve(item.getRelativePath()).normalize();
        Path folder = video.getParent();

        if (folder == null || !folder.startsWith(root) || folder.equals(root)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Put this film in a folder of its own first, then sync.");
        }
        if (!Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS) || !Files.isWritable(folder)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "This film's folder can't be written to.");
        }

        return video;
    }

    private MetadataProvider provider(String providerId) {
        MetadataProvider provider = providers.find(providerId).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "That metadata provider isn't enabled."));
        provider.notReadyReason().ifPresent(reason -> {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
        });
        return provider;
    }

    private final Map<String, List<String>> offered = new ConcurrentHashMap<>();

    private String keep(Pending plan, List<String> ids) {
        Instant now = Instant.now();
        pending.values().removeIf(p -> p.expiresAt().isBefore(now));
        while (pending.size() >= MAX_PENDING) {
            pending.keySet().stream().findFirst().ifPresent(pending::remove);
        }
        offered.keySet().retainAll(pending.keySet());

        String token = UUID.randomUUID().toString();
        pending.put(token, plan);
        offered.put(token, ids);
        return token;
    }

    private Pending plan(String mediaItemId, String token) {
        Pending plan = token == null ? null : pending.get(token);

        if (plan == null || plan.expiresAt().isBefore(Instant.now())
                || !plan.mediaItemId().equals(mediaItemId)) {
            throw new ResponseStatusException(HttpStatus.GONE,
                    "That search has expired. Search again.");
        }
        return plan;
    }

    private String stamp(VideoMetadata current, Path folder) {
        List<Object> parts = new ArrayList<>();
        for (Field field : VALUES) {
            parts.add(field.current().apply(current));
        }
        parts.add(names(current.getGenres(), GenreDTO::getName).stream().sorted().toList());
        parts.add(names(current.getStudios(), StudioDTO::getName).stream().sorted().toList());
        parts.add(names(current.getDirectors(), PersonDTO::getName).stream().sorted().toList());
        parts.add(names(current.getWriters(), PersonDTO::getName).stream().sorted().toList());
        parts.add(names(current.getActors(), ActorDTO::getName).stream().sorted().toList());
        parts.add(names(current.getTags(), TagDTO::getName).stream().sorted().toList());
        parts.add(current.getExtra());
        PICTURES.forEach(key -> parts.add(existing(folder, key)));
        parts.add(nfoFileService.changedAt(folder));
        return parts.toString();
    }
}
