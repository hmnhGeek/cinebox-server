package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.dto.AssistantDtos.ChatResponse;
import com.webvideoplayer.player.dto.AssistantDtos.ChatResult;
import com.webvideoplayer.player.dto.AssistantDtos.ImportCandidate;
import com.webvideoplayer.player.dto.AssistantDtos.ImportPlan;
import com.webvideoplayer.player.dto.VideoMetadata;
import com.webvideoplayer.player.entities.Collection;
import com.webvideoplayer.player.entities.MediaItem;
import com.webvideoplayer.player.enums.CollectionSyncStatus;
import com.webvideoplayer.player.metadata.MetadataProvider;
import com.webvideoplayer.player.metadata.MetadataProvider.ImageKind;
import com.webvideoplayer.player.metadata.MetadataProviderException;
import com.webvideoplayer.player.metadata.MovieDetails;
import com.webvideoplayer.player.metadata.MovieNfoWriter;
import com.webvideoplayer.player.metadata.ProviderRegistry;
import com.webvideoplayer.player.metadata.SearchQuery;
import com.webvideoplayer.player.metadata.SearchResult;
import com.webvideoplayer.player.repositories.MediaItemRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Moves a movie file from anywhere on this computer into a collection and
 * builds its metadata from a {@link MetadataProvider}: TMDB or an external one.
 *
 * Used by the assistant chat and by the "Add film" dialog.
 *
 * Safety rules:
 *  - Nothing happens until the user picks a match (a two-step flow).
 *  - Only the file the user named in the first step can be moved: the file
 *    path is held on the server under a one-time token.
 *  - Details are fetched BEFORE anything is touched on disk.
 *  - The move never overwrites: an existing destination aborts the import.
 *  - Across drives the file is copied to a temporary name, its size is
 *    verified, and only then is the original removed.
 *  - Files already inside a collection can never be moved.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MovieImportService {

    public static final Set<String> VIDEO_EXTENSIONS = Set.of(
            ".mp4", ".mkv", ".avi", ".mov", ".webm", ".m4v", ".ts"
    );

    private static final Duration PLAN_TTL = Duration.ofMinutes(20);
    private static final int MAX_PENDING = 20;
    private static final int MAX_CANDIDATES = 5;
    private static final int MAX_OVERVIEW_CHARS = 140;
    private static final int MAX_NAME_CHARS = 120;

    /* An ID can end up in a folder name, so nothing else is offered. */
    private static final Pattern ITEM_ID = Pattern.compile("[A-Za-z0-9._-]{1,100}");

    private static final Pattern YEAR =
            Pattern.compile("(?<![0-9])(19\\d{2}|20\\d{2})(?![0-9])");
    private static final Pattern QUALITY_TAG = Pattern.compile(
            "(?i)\\b(480p|576p|720p|1080p|2160p|4k|uhd|bluray|blu-ray|brrip"
                    + "|bdrip|webrip|web-dl|webdl|hdrip|dvdrip|x264|x265|h264"
                    + "|h265|hevc|hdr|remux|extended|unrated|proper)\\b"
    );
    private static final Pattern RESERVED_NAME = Pattern.compile(
            "(?i)(con|prn|aux|nul|com[1-9]|lpt[1-9])(\\..*)?"
    );

    /** What became of a confirmed import. {@code video} is null until it has been indexed. */
    public record Outcome(boolean added, String message, VideoMetadata video) {
    }

    private record PendingImport(
            Path source,
            String collectionId,
            Set<String> candidateIds,
            String providerId,
            /* Picture references of the matches that have one, by candidate ID. */
            Map<String, String> pictures,
            Instant expiresAt
    ) {
    }

    private final Map<String, PendingImport> pending =
            new ConcurrentHashMap<>();

    private final ProviderRegistry providers;
    private final MovieNfoWriter nfoWriter;
    private final CollectionService collectionService;
    private final MediaCatalogSyncService catalogSyncService;
    private final MediaCatalogAsyncService catalogAsyncService;
    private final MediaItemRepository mediaItemRepository;

    /* ---------------------------------------------------------------
     * Step 1: check the request and offer matches
     * ------------------------------------------------------------- */

    public ChatResponse prepare(
            String rawPath,
            List<Collection> collections,
            String collectionName,
            String requestedTitle,
            Integer requestedYear
    ) {
        return prepare(rawPath, collections, collectionName, requestedTitle, requestedYear,
                ProviderRegistry.BUILT_IN, null);
    }

    /** As above, with a chosen provider and whatever else the user knows about the film. */
    public ChatResponse prepare(
            String rawPath,
            List<Collection> collections,
            String collectionName,
            String requestedTitle,
            Integer requestedYear,
            String providerId,
            SearchQuery filters
    ) {
        MetadataProvider provider = providers.find(providerId).orElse(null);

        if (provider == null) {
            return reply("That metadata provider isn't enabled.");
        }

        Optional<String> notReady = provider.notReadyReason();

        if (notReady.isPresent()) {
            return reply(notReady.get());
        }

        Path source;

        try {
            source = Path.of(rawPath).toAbsolutePath().normalize();
        } catch (InvalidPathException e) {
            return reply("That doesn't look like a valid file path.");
        }

        Optional<String> sourceProblem = checkSource(source);

        if (sourceProblem.isPresent()) {
            return reply(sourceProblem.get());
        }

        Collection collection;

        if (collections.isEmpty()) {
            return reply(
                    "I can't see any available collections to import into."
            );
        }

        if (collectionName != null && !collectionName.isBlank()) {
            collection = findCollection(collections, collectionName);

            if (collection == null) {
                return reply(
                        "I couldn't find an available collection called \""
                                + collectionName + "\". Available: "
                                + collectionNames(collections) + "."
                );
            }
        } else if (collections.size() == 1) {
            collection = collections.getFirst();
        } else {
            return reply(
                    "Which collection should I move it into? Available: "
                            + collectionNames(collections) + "."
            );
        }

        String fileName = source.getFileName().toString();

        String title = requestedTitle == null || requestedTitle.isBlank()
                ? guessTitle(fileName)
                : requestedTitle.trim();

        Integer year = requestedYear != null
                ? requestedYear
                : guessYear(fileName);

        List<SearchResult> matches;

        try {
            SearchQuery query = filters == null
                    ? SearchQuery.of(title, year, fileName)
                    : filters.forFile(title, year, fileName);
            matches = provider.search(query);

            if (matches.isEmpty() && year != null) {
                matches = provider.search(query.withoutYear());
            }
        } catch (MetadataProviderException e) {
            return reply(sentence(e.getMessage()));
        }

        if (matches.isEmpty()) {
            return reply(
                    provider.name() + " has no movie matching \"" + title + "\". Try the "
                            + "exact title, and the year."
            );
        }

        List<SearchResult> top = matches.stream()
                .filter(match -> ITEM_ID.matcher(match.id()).matches())
                .limit(MAX_CANDIDATES)
                .toList();

        purgeExpired();

        String token = UUID.randomUUID().toString();

        pending.put(token, new PendingImport(
                source,
                collection.getId(),
                top.stream().map(SearchResult::id).collect(Collectors.toSet()),
                provider.id(),
                top.stream()
                        .filter(match -> match.poster() != null)
                        .collect(Collectors.toMap(SearchResult::id, SearchResult::poster,
                                (first, second) -> first)),
                Instant.now().plus(PLAN_TTL)
        ));

        List<ImportCandidate> candidates = top.stream()
                .map(match -> new ImportCandidate(
                        match.id(),
                        match.title(),
                        match.year(),
                        truncate(match.overview(), MAX_OVERVIEW_CHARS),
                        match.poster() != null
                ))
                .toList();

        return new ChatResponse(
                "Found these on " + provider.name()
                        + ". Pick the right movie and I'll move "
                        + "the file into \"" + collection.getTitle()
                        + "\" and set up its details.",
                List.of(),
                "IMPORT_CONFIRM",
                null,
                List.of(),
                new ImportPlan(
                        token,
                        fileName,
                        collection.getTitle(),
                        candidates
                )
        );
    }

    /* ---------------------------------------------------------------
     * Step 2: the user picked a match, so do the import
     * ------------------------------------------------------------- */

    public ChatResponse confirm(String token, String itemId) {
        Outcome outcome = add(token, itemId);

        if (outcome.video() == null) {
            return reply(outcome.message());
        }

        return new ChatResponse(
                outcome.message(),
                List.of(new ChatResult(outcome.video(), null))
        );
    }

    public Outcome add(String token, String itemId) {
        PendingImport plan = token == null ? null : pending.remove(token);

        if (plan == null || plan.expiresAt().isBefore(Instant.now())) {
            return failed(
                    "That import request has expired. Search again to "
                            + "start over."
            );
        }

        if (!plan.candidateIds().contains(itemId)) {
            return failed("That wasn't one of the options I offered.");
        }

        MetadataProvider provider = providers.find(plan.providerId()).orElse(null);

        if (provider == null) {
            return failed("That metadata provider isn't enabled any more.");
        }

        Optional<String> notReady = provider.notReadyReason();

        if (notReady.isPresent()) {
            return failed(notReady.get());
        }

        Collection collection = collectionService.getMovieCollections()
                .stream()
                .filter(c -> c.getId().equals(plan.collectionId()))
                .findFirst()
                .orElse(null);

        if (collection == null) {
            return failed(
                    "That collection's folder is unavailable. "
                            + "Nothing was moved."
            );
        }

        Path source = plan.source();
        Optional<String> sourceProblem = checkSource(source);

        if (sourceProblem.isPresent()) {
            return failed(sourceProblem.get() + " Nothing was moved.");
        }

        MovieDetails movie;

        try {
            movie = provider.details(itemId);
        } catch (MetadataProviderException e) {
            // Nothing has been touched yet, so the user can try again.
            pending.put(token, plan);

            return failed(sentence(e.getMessage()) + " Nothing was moved; try again.");
        }

        Path root = Path.of(collection.getFolder())
                .toAbsolutePath()
                .normalize();

        String baseName = folderName(movie);
        String extension = extensionOf(source.getFileName().toString());
        Path folder = root.resolve(baseName).normalize();

        if (!folder.startsWith(root) || folder.equals(root)) {
            return failed("I couldn't build a safe folder name for that "
                    + "movie. Nothing was moved.");
        }

        if (Files.exists(folder)) {
            return failed(
                    "\"" + baseName + "\" already exists in \""
                            + collection.getTitle() + "\". Nothing was "
                            + "moved."
            );
        }

        // Fetch images first so nothing is half-done if the provider is slow.
        byte[] poster = provider.image(movie.poster(), ImageKind.POSTER);
        byte[] backdrop = provider.image(movie.backdrop(), ImageKind.BACKDROP);

        Path target = folder.resolve(baseName + extension);
        boolean sourceRemoved;

        try {
            Files.createDirectory(folder);
            sourceRemoved = safeMove(source, target);

        } catch (IOException e) {
            removeEmptyFolder(folder);
            log.warn("Movie import failed while moving: {}", e.toString());

            return failed(
                    "I couldn't move the file (" + friendly(e) + "). Your "
                            + "original file is untouched."
            );
        }

        List<String> notes = new ArrayList<>();

        if (!sourceRemoved) {
            notes.add("The movie was copied but I couldn't remove the "
                    + "original; you can delete it yourself.");
        }

        writeImage(folder, "poster", poster, notes, "poster");
        // "thumbnail" is the picture CineBox shows, so a poster stands in for a missing backdrop.
        writeImage(folder, "thumbnail", backdrop != null ? backdrop : poster, notes, "backdrop");

        try {
            nfoWriter.write(folder, provider.id(), movie);
        } catch (IOException e) {
            log.warn("Could not write NFO: {}", e.toString());
            notes.add("I couldn't write the NFO file.");
        }

        MediaItem item = index(collection, root, target, notes);

        StringBuilder text = new StringBuilder();
        text.append("Done! \"").append(baseName).append("\" is now in \"")
                .append(collection.getTitle()).append("\". The file was ")
                .append("moved (not copied) and its details added from ")
                .append(provider.name()).append('.');

        notes.forEach(note -> text.append(' ').append(note));

        VideoMetadata video = item == null
                ? null
                : collectionService.mapToVideoMetadata(List.of(item))
                        .getFirst();

        return new Outcome(true, text.toString(), video);
    }

    /** The picture of an offered match, fetched by CineBox so the browser never does. */
    public Optional<byte[]> picture(String token, String itemId) {
        PendingImport plan = token == null ? null : pending.get(token);
        String reference = plan == null || itemId == null ? null : plan.pictures().get(itemId);

        if (reference == null) {
            return Optional.empty();
        }

        return providers.find(plan.providerId())
                .map(provider -> provider.image(reference, ImageKind.POSTER));
    }

    /* ---------------------------------------------------------------
     * Helpers
     * ------------------------------------------------------------- */

    /* Provider messages may or may not end with a full stop. */
    private static String sentence(String message) {
        return message.endsWith(".") ? message : message + ".";
    }

    /** Returns a user-facing problem with the source file, if any. */
    private Optional<String> checkSource(Path source) {
        String name = source.getFileName() == null
                ? ""
                : source.getFileName().toString();

        if (!VIDEO_EXTENSIONS.contains(extensionOf(name))) {
            return Optional.of(
                    "That isn't a supported video file (mp4, mkv, avi, "
                            + "mov, webm, m4v or ts)."
            );
        }

        if (!Files.isRegularFile(source, LinkOption.NOFOLLOW_LINKS)) {
            return Optional.of("I can't find a file at that path.");
        }

        if (!Files.isReadable(source)) {
            return Optional.of("I can't read that file.");
        }

        // Every kind of collection: a file that belongs to one is never moved out of it.
        for (Collection collection : collectionService.getAllCollections()) {
            Path root = Path.of(collection.getFolder())
                    .toAbsolutePath()
                    .normalize();

            if (source.startsWith(root)) {
                return Optional.of(
                        "That file is already inside the \""
                                + collection.getTitle() + "\" collection."
                );
            }
        }

        return Optional.empty();
    }

    /**
     * Moves the file without ever overwriting. Returns false when the
     * copy succeeded but the original could not be removed.
     */
    private boolean safeMove(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            return true;
        } catch (AtomicMoveNotSupportedException e) {
            // Different drive: copy, verify, then remove the original.
        }

        Path part = target.resolveSibling(
                target.getFileName() + ".part"
        );

        try {
            Files.copy(source, part);

            if (Files.size(part) != Files.size(source)) {
                throw new IOException("The copy was incomplete");
            }

            Files.move(
                    part,
                    target,
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE
            );

        } catch (IOException e) {
            Files.deleteIfExists(part);
            Files.deleteIfExists(target);
            throw e;
        }

        try {
            Files.delete(source);
            return true;
        } catch (IOException e) {
            log.warn("Copied the movie but could not remove the original");
            return false;
        }
    }

    private void writeImage(
            Path folder,
            String name,
            byte[] bytes,
            List<String> notes,
            String label
    ) {
        if (bytes == null) {
            notes.add("No " + label + " was available.");
            return;
        }

        String extension = (bytes[0] & 0xFF) == 0x89 ? ".png" : ".jpg";

        try {
            Files.write(
                    folder.resolve(name + extension),
                    bytes,
                    java.nio.file.StandardOpenOption.CREATE_NEW
            );
        } catch (IOException e) {
            notes.add("I couldn't save the " + label + ".");
        }
    }

    /** Scans the collection so the new movie is indexed, then finds it. */
    private MediaItem index(
            Collection collection,
            Path root,
            Path target,
            List<String> notes
    ) {
        CollectionSyncStatus status =
                catalogAsyncService.getSyncStatus(collection.getId());

        if (status == CollectionSyncStatus.IN_PROGRESS
                || status == CollectionSyncStatus.QUEUED) {
            notes.add("A library scan is already running, so the movie "
                    + "will appear after the next scan.");
            return null;
        }

        try {
            catalogSyncService.synchronizeCollection(collection.getId());
        } catch (IOException | RuntimeException e) {
            log.warn("Sync after import failed: {}", e.toString());
            notes.add("It will show up after you run a library sync.");
            return null;
        }

        String relativePath = root.relativize(target)
                .toString()
                .replace('\\', '/');

        return mediaItemRepository
                .findByCollection_IdAndRelativePath(
                        collection.getId(),
                        relativePath
                )
                .orElseGet(() -> {
                    notes.add("It will show up after you run a library sync.");
                    return null;
                });
    }

    private void removeEmptyFolder(Path folder) {
        try {
            Files.deleteIfExists(folder); // only succeeds when empty
        } catch (IOException ignored) {
            // A non-empty folder is left alone on purpose.
        }
    }

    private void purgeExpired() {
        Instant now = Instant.now();
        pending.values().removeIf(plan -> plan.expiresAt().isBefore(now));

        while (pending.size() >= MAX_PENDING) {
            pending.keySet().stream().findFirst().ifPresent(pending::remove);
        }
    }

    private Collection findCollection(
            List<Collection> collections,
            String name
    ) {
        String wanted = name.trim().toLowerCase(Locale.ROOT);

        return collections.stream()
                .filter(c -> c.getTitle() != null
                        && c.getTitle().trim().toLowerCase(Locale.ROOT)
                        .equals(wanted))
                .findFirst()
                .or(() -> collections.stream()
                        .filter(c -> c.getTitle() != null
                                && c.getTitle().toLowerCase(Locale.ROOT)
                                .contains(wanted))
                        .findFirst())
                .orElse(null);
    }

    private String collectionNames(List<Collection> collections) {
        return collections.stream()
                .map(c -> "\"" + c.getTitle() + "\"")
                .collect(Collectors.joining(", "));
    }

    /** "Title (Year)", made safe for Windows file names. */
    private String folderName(MovieDetails movie) {
        String name = movie.title()
                .replaceAll("[<>:\"/\\\\|?*\\p{Cntrl}]", " ")
                .replaceAll("\\s+", " ")
                .trim();

        if (name.length() > MAX_NAME_CHARS) {
            name = name.substring(0, MAX_NAME_CHARS).trim();
        }

        if (movie.year() != null) {
            name = name + " (" + movie.year() + ")";
        }

        name = name.replaceAll("[. ]+$", "");

        if (name.isBlank() || RESERVED_NAME.matcher(name).matches()) {
            name = "Movie " + movie.id();
        }

        return name;
    }

    static String guessTitle(String fileName) {
        String base = stripExtension(fileName)
                .replaceAll("[._]+", " ")
                .replaceAll("[\\[\\](){}]", " ");

        int cut = base.length();

        Matcher quality = QUALITY_TAG.matcher(base);

        if (quality.find()) {
            cut = quality.start();
        }

        Matcher year = YEAR.matcher(base);
        int lastYear = -1;

        while (year.find()) {
            if (year.start() > 0) {
                lastYear = year.start();
            }
        }

        if (lastYear > 0 && lastYear < cut) {
            cut = lastYear;
        }

        String title = base.substring(0, cut)
                .replaceAll("[\\s-]+$", "")
                .replaceAll("\\s+", " ")
                .trim();

        return title.isEmpty() ? stripExtension(fileName) : title;
    }

    static Integer guessYear(String fileName) {
        Matcher year = YEAR.matcher(stripExtension(fileName));
        Integer found = null;

        while (year.find()) {
            if (year.start() > 0) {
                found = Integer.parseInt(year.group(1));
            }
        }

        return found;
    }

    private static String stripExtension(String fileName) {
        int dot = fileName.lastIndexOf('.');
        return dot > 0 ? fileName.substring(0, dot) : fileName;
    }

    private static String extensionOf(String fileName) {
        int dot = fileName.lastIndexOf('.');

        return dot < 0
                ? ""
                : fileName.substring(dot).toLowerCase(Locale.ROOT);
    }

    private String friendly(IOException e) {
        String message = e.getMessage();

        if (e instanceof java.nio.file.FileSystemException
                && message != null
                && message.contains("being used by another process")) {
            return "it's being used by another program";
        }

        if (e instanceof java.nio.file.AccessDeniedException) {
            return "access was denied";
        }

        return "an I/O error occurred";
    }

    private String truncate(String text, int max) {
        if (text == null) {
            return "";
        }

        return text.length() <= max
                ? text
                : text.substring(0, max - 1).trim() + "…";
    }

    private Outcome failed(String message) {
        return new Outcome(false, message, null);
    }

    private ChatResponse reply(String text) {
        return new ChatResponse(text, List.of());
    }
}
