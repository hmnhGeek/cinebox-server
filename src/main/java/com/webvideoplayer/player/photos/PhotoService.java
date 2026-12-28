package com.webvideoplayer.player.photos;

import com.webvideoplayer.player.auth.CurrentUser;
import com.webvideoplayer.player.auth.CollectionGrantRepository;
import com.webvideoplayer.player.entities.PhotoCollection;
import com.webvideoplayer.player.photos.PhotoDtos.BrowseDTO;
import com.webvideoplayer.player.photos.PhotoDtos.CollectionDTO;
import com.webvideoplayer.player.photos.PhotoDtos.CoverDTO;
import com.webvideoplayer.player.photos.PhotoDtos.Crumb;
import com.webvideoplayer.player.photos.PhotoDtos.ImageDTO;
import com.webvideoplayer.player.photos.PhotoDtos.ImagePageDTO;
import com.webvideoplayer.player.photos.PhotoDtos.SubAlbumDTO;
import com.webvideoplayer.player.repositories.PhotoCollectionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageOutputStream;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.Optional;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Read-only browsing of photo folders. The photos themselves are never changed. The only thing
 * written to disk is a small cache of thumbnails in a hidden folder next to the photos; when that
 * folder cannot be written, thumbnails are made on the fly instead.
 */
@Service
@RequiredArgsConstructor
public class PhotoService {

    static final String THUMB_FOLDER = ".cinebox-thumbs";
    /** Photos above this many pixels are not decoded for previews (guards memory). */
    static final long MAX_PIXELS = 300_000_000L;
    static final Set<Integer> THUMB_SIZES = Set.of(320, 640, 1600);
    private static final Set<String> EXTENSIONS =
            Set.of(".jpg", ".jpeg", ".png", ".webp", ".gif", ".bmp");
    private static final int MAX_PAGE_SIZE = 200;
    private static final int COVERS = 3;
    private static final int COVER_SEARCH_LIMIT = 60;
    private static final int MAX_DEPTH = 12;

    private static final int MAX_NAME = 80;
    private static final int MIX_ALBUMS = 6;

    private final PhotoCollectionRepository collections;
    private final CurrentUser currentUser;
    private final CollectionGrantRepository grants;

    // ---- collections ----

    /** A collection together with its real root folder. */
    record Root(PhotoCollection collection, Path path) {
    }

    /** Whether this collection is reachable and the signed-in viewer may see it. */
    public boolean isVisible(String collectionId) {
        return availableRoots().stream().anyMatch(root -> root.collection().getId().equals(collectionId));
    }

    /** The reachable collections the signed-in viewer may see. */
    List<Root> availableRoots() {
        currentUser.require();
        return allAvailableRoots().stream()
                .filter(root -> currentUser.maySeePhotoCollection(root.collection().getId()))
                .toList();
    }

    /** Every collection whose folder can be reached right now. For background work only. */
    List<Root> allAvailableRoots() {
        List<Root> out = new ArrayList<>();
        for (PhotoCollection collection : collections.findAllByOrderByNameAsc()) {
            if (collection.getFolder() == null) {
                continue;
            }
            try {
                out.add(new Root(collection, realRoot(collection)));
            } catch (ResponseStatusException ex) {
                // Not reachable (for example an unplugged drive): left out, like in the list.
            }
        }
        return out;
    }

    /**
     * The list is answered from what was last counted, so it appears at once even when the folders
     * are on a slow drive. Counting walks every folder, so it happens in the background: once when
     * the app starts, and again whenever an answer is older than {@link #REFRESH_AFTER_MILLIS}. Adding,
     * renaming and removing a collection are reflected immediately, and a folder going away or
     * coming back is noticed on every request (one cheap check each).
     */
    static final long REFRESH_AFTER_MILLIS = 5_000;

    private record Counted(String name, String description, String folder, long at, CollectionDTO summary) {
    }

    private final java.util.concurrent.ConcurrentHashMap<String, Counted> counted =
            new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.Set<String> refreshing = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final java.util.concurrent.ExecutorService counter =
            java.util.concurrent.Executors.newSingleThreadExecutor(runnable -> {
                Thread thread = new Thread(runnable, "photo-counter");
                thread.setDaemon(true);
                return thread;
            });

    /** Counts every collection once the app is up, so the first visit is already instant. */
    @org.springframework.context.event.EventListener(org.springframework.boot.context.event.ApplicationReadyEvent.class)
    void warmUp() {
        for (PhotoCollection collection : collections.findAllByOrderByNameAsc()) {
            refreshLater(collection);
            String key = collection.getId() + "|";
            try {
                counter.submit(() -> {
                    try {
                        browsed.put(key, new Browsed(collection.getName(), collection.getDescription(), System.currentTimeMillis(),
                                computeBrowse(collection, "")));
                    } catch (RuntimeException ex) {
                        // Counted on the first visit instead.
                    }
                });
            } catch (java.util.concurrent.RejectedExecutionException ex) {
                return;
            }
        }
    }

    @jakarta.annotation.PreDestroy
    void stopCounting() {
        counter.shutdownNow();
    }

    /** Forgets what was counted (used when a fresh count is needed straight away). */
    void forgetCounts() {
        counted.clear();
        browsed.clear();
    }

    private void refreshLater(PhotoCollection collection) {
        String id = collection.getId();
        if (!refreshing.add(id)) {
            return;
        }
        try {
            counter.submit(() -> {
                try {
                    store(collection, summary(collection));
                } catch (RuntimeException ex) {
                    // Try again on the next request.
                } finally {
                    refreshing.remove(id);
                }
            });
        } catch (java.util.concurrent.RejectedExecutionException ex) {
            refreshing.remove(id);
        }
    }

    private void store(PhotoCollection collection, CollectionDTO summary) {
        counted.put(collection.getId(), new Counted(collection.getName(), collection.getDescription(),
                collection.getFolder(),
                System.currentTimeMillis(), summary));
    }

    /** What was last counted for a collection, if it has been; reads nothing from disk. */
    Optional<CollectionDTO> countedSummary(String id) {
        return Optional.ofNullable(counted.get(id)).map(Counted::summary);
    }

    public List<CollectionDTO> listCollections() {
        List<CollectionDTO> out = new ArrayList<>();
        java.util.Set<String> live = new java.util.HashSet<>();
        long now = System.currentTimeMillis();

        for (PhotoCollection collection : collections.findAllByOrderByNameAsc()) {
            live.add(collection.getId());
            if (!currentUser.maySeePhotoCollection(collection.getId())) {
                continue;
            }
            Counted known = counted.get(collection.getId());
            boolean reachable = collection.getFolder() != null
                    && Files.isDirectory(Paths.get(collection.getFolder()));

            CollectionDTO shown;
            if (known == null || !java.util.Objects.equals(known.folder, collection.getFolder())
                    || known.summary.available() != reachable) {
                // Never counted, moved, or just came back or went away: count now.
                shown = summary(collection);
                store(collection, shown);
            } else {
                CollectionDTO old = known.summary;
                shown = java.util.Objects.equals(known.name, collection.getName())
                        && java.util.Objects.equals(known.description, collection.getDescription()) ? old
                        : new CollectionDTO(old.id(), collection.getName(), old.folder(), old.available(),
                                collection.getDescription(), old.albumCount(), old.photoCount(), old.covers());
                if (now - known.at > REFRESH_AFTER_MILLIS) {
                    refreshLater(collection);
                }
            }
            // Like movie collections, one whose folder is not reachable (an unplugged
            // drive, a renamed folder) is left out until the folder is back.
            if (shown.available()) {
                // Where a collection is on disk is the administrator's business.
                out.add(currentUser.isAdmin() ? shown : new CollectionDTO(shown.id(), shown.name(), null,
                        true, shown.description(), shown.albumCount(), shown.photoCount(), shown.covers()));
            }
        }
        counted.keySet().retainAll(live);
        return out;
    }

    /**
     * A collection is one folder on disk, anywhere. Its sub-folders are found automatically
     * as albums every time it is opened, so there is nothing to sync.
     */
    public CollectionDTO createCollection(String name, String folder, String description) {
        Path path = existingFolder(folder);
        String stored = path.toString();
        if (collections.existsByFolder(stored)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "That folder is already a collection");
        }
        String label = name == null || name.isBlank() ? folderName(path) : cleanName(name);
        PhotoCollection saved = collections.save(new PhotoCollection(null, label, stored, cleanDescription(description)));
        CollectionDTO created = summary(saved);
        store(saved, created); // already counted, so the list shows it without counting again
        return created;
    }

    /** Changes the name and, when one is given, the description. The folder is never touched. */
    public CollectionDTO renameCollection(String id, String name, String description) {
        PhotoCollection collection = collection(id);
        collection.setName(cleanName(name));
        if (description != null) {
            collection.setDescription(cleanDescription(description));
        }
        return summary(collections.save(collection));
    }

    /** Removes the collection from CineBox only. The folder and its photos are left untouched. */
    public void deleteCollection(String id) {
        collection(id);
        collections.deleteById(id);
        grants.deleteByCollectionId(id);
    }

    CollectionDTO summary(PhotoCollection collection) {
        if (collection.getFolder() == null || !Files.isDirectory(Paths.get(collection.getFolder()))) {
            return new CollectionDTO(collection.getId(), collection.getName(), collection.getFolder(),
                    false, collection.getDescription(), 0, 0, List.of());
        }
        Path root = Paths.get(collection.getFolder());
        Scan top = scan(root);
        int photos = top.images.size();
        List<List<CoverDTO>> perAlbum = new ArrayList<>();
        int albums = 0;
        for (Path folder : top.folders) {
            Scan inside = scanOrNull(folder);
            if (inside == null || !hasPhotos(inside)) {
                continue;
            }
            albums++;
            photos += inside.images.size();
            if (perAlbum.size() < MIX_ALBUMS) {
                perAlbum.add(covers(collection.getId(), root, relative(root, folder), inside));
            }
        }
        if (!top.images.isEmpty()) {
            perAlbum.add(covers(collection.getId(), root, "", top));
        }
        return new CollectionDTO(collection.getId(), collection.getName(), collection.getFolder(), true,
                collection.getDescription(), albums, photos, mixCovers(perAlbum));
    }

    /** One cover from each album in turn, so a collection shows a mix. */
    private static List<CoverDTO> mixCovers(List<List<CoverDTO>> perAlbum) {
        List<CoverDTO> out = new ArrayList<>();
        for (int round = 0; round < COVERS && out.size() < COVERS; round++) {
            for (List<CoverDTO> covers : perAlbum) {
                if (round < covers.size() && out.size() < COVERS) {
                    out.add(covers.get(round));
                }
            }
        }
        return out;
    }

    // ---- browsing ----

    private record Browsed(String name, String description, long at, BrowseDTO result) {
    }

    private final java.util.concurrent.ConcurrentHashMap<String, Browsed> browsed =
            new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.Set<String> browsing = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /**
     * Opening an album counts its sub-albums and picks covers, which walks the folders. Like the
     * collection list, the answer is kept and returned at once, and recounted in the background
     * when it is more than {@link #REFRESH_AFTER_MILLIS} old. The path is checked on every call.
     */
    public BrowseDTO browse(String collectionId, String path) {
        PhotoCollection collection = collection(collectionId);
        Path root = realRoot(collection);
        resolveDir(root, path); // refuses anything outside the collection, every time
        String key = collectionId + "|" + (path == null ? "" : path);
        Browsed known = browsed.get(key);
        if (known == null || !java.util.Objects.equals(known.name, collection.getName())) {
            BrowseDTO fresh = computeBrowse(collection, path);
            if (browsed.size() >= 300) {
                browsed.clear(); // a long session of browsing: start over rather than grow
            }
            browsed.put(key, new Browsed(collection.getName(), collection.getDescription(), System.currentTimeMillis(), fresh));
            return fresh;
        }
        if (!java.util.Objects.equals(known.description, collection.getDescription())) {
            // Only the description changed: no need to count the folders again.
            BrowseDTO old = known.result;
            BrowseDTO edited = new BrowseDTO(old.collectionId(), old.collectionName(), collection.getDescription(),
                    old.path(), old.name(), old.breadcrumb(), old.photoCount(), old.albums(), old.covers());
            browsed.put(key, new Browsed(collection.getName(), collection.getDescription(), known.at, edited));
            known = browsed.get(key);
        }
        if (System.currentTimeMillis() - known.at > REFRESH_AFTER_MILLIS && browsing.add(key)) {
            try {
                counter.submit(() -> {
                    try {
                        browsed.put(key, new Browsed(collection.getName(), collection.getDescription(), System.currentTimeMillis(),
                                computeBrowse(collection, path)));
                    } catch (RuntimeException ex) {
                        browsed.remove(key); // folder gone or unreadable: count again next time
                    } finally {
                        browsing.remove(key);
                    }
                });
            } catch (java.util.concurrent.RejectedExecutionException ex) {
                browsing.remove(key);
            }
        }
        return known.result;
    }

    private BrowseDTO computeBrowse(PhotoCollection collection, String path) {
        Path root = realRoot(collection);
        Path dir = resolveDir(root, path);
        Scan scan = scan(dir);
        String rel = relative(root, dir);

        List<SubAlbumDTO> subs = new ArrayList<>();
        for (Path folder : scan.folders) {
            // A folder with no photos anywhere inside it is not an album, so it is not listed.
            Scan child = scanOrNull(folder);
            if (child == null || !hasPhotos(child)) {
                continue;
            }
            String childRel = relative(root, folder);
            int nested = 0;
            for (Path inner : child.folders) {
                if (containsPhotos(inner, 1)) {
                    nested++;
                }
            }
            subs.add(new SubAlbumDTO(childRel, folder.getFileName().toString(),
                    child.images.size(), nested, modified(folder),
                    covers(collection.getId(), root, childRel, child)));
        }
        // A few photos to dress the page header: one from each album in turn, so a
        // collection shows a mix, with this folder's own photos as one more source.
        List<List<CoverDTO>> perAlbum = new ArrayList<>();
        for (SubAlbumDTO sub : subs) {
            if (perAlbum.size() < MIX_ALBUMS) {
                perAlbum.add(sub.covers());
            }
        }
        if (!scan.images.isEmpty()) {
            perAlbum.add(covers(collection.getId(), root, rel));
        }
        return new BrowseDTO(collection.getId(), collection.getName(), collection.getDescription(), rel,
                rel.isEmpty() ? collection.getName() : dir.getFileName().toString(),
                breadcrumb(rel), scan.images.size(), subs, mixCovers(perAlbum));
    }

    public ImagePageDTO listImages(String collectionId, String path, int page, int size) {
        if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
            throw bad("Invalid page request");
        }
        Path root = realRoot(collection(collectionId));
        Path dir = resolveDir(root, path);
        List<Path> images = scan(dir).images;
        if (page == 0 && !images.isEmpty()) {
            // An album that looks empty may just be unreadable right now: leave its cache alone.
            pruneOrphanThumbnails(dir);
        }
        long total = images.size();
        int totalPages = total == 0 ? 0 : (int) ((total + size - 1) / size);
        int from = (int) Math.min((long) page * size, total);
        int to = (int) Math.min((long) from + size, total);
        List<ImageDTO> out = new ArrayList<>();
        for (Path file : images.subList(from, to)) {
            int[] dims = dimensions(file);
            out.add(new ImageDTO(encode(file.getFileName().toString()),
                    file.getFileName().toString(), dims[0], dims[1], size(file), modified(file)));
        }
        return new ImagePageDTO(page, size, total, totalPages, page + 1 < totalPages, out);
    }

    /** A photo ready to send: its bytes, content type and last-modified time. */
    public record Served(byte[] bytes, Path file, String contentType, long modifiedAt) {
    }

    /** Returns the original file (size 0) or a cached JPEG thumbnail of the requested size. */
    public Served image(String collectionId, String path, String imageId, int thumbSize) {
        return served(realRoot(collection(collectionId)), path, imageId, thumbSize);
    }

    /** As {@link #image}, for a caller that has already decided the viewer may have the photo. */
    Served served(Path root, String path, String imageId, int thumbSize) {
        Path dir = resolveDir(root, path);
        Path file = resolveFile(dir, decode(imageId));
        if (thumbSize == 0) {
            return new Served(null, file, contentType(file), modified(file));
        }
        if (!THUMB_SIZES.contains(thumbSize)) {
            throw bad("Unsupported thumbnail size");
        }
        return new Served(thumbnail(dir, file, thumbSize), file, "image/jpeg", modified(file));
    }

    // ---- scanning ----

    record Scan(List<Path> folders, List<Path> images, long imageBytes) {
        Scan(List<Path> folders, List<Path> images) {
            this(folders, images, 0);
        }
    }

    Scan scan(Path dir) {
        List<Path> folders = new ArrayList<>();
        List<Path> images = new ArrayList<>();
        long imageBytes = 0;
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir)) {
            for (Path p : stream) {
                String name = p.getFileName().toString();
                if (name.startsWith(".")) {
                    continue;
                }
                // One look at each entry (not three): on a slow or network drive every call counts.
                BasicFileAttributes attrs;
                try {
                    attrs = Files.readAttributes(p, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                } catch (IOException ex) {
                    continue;
                }
                if (attrs.isSymbolicLink()) {
                    continue;
                }
                if (attrs.isDirectory()) {
                    folders.add(p);
                } else if (attrs.isRegularFile() && isImage(name)) {
                    images.add(p);
                    imageBytes += attrs.size();
                }
            }
        } catch (IOException | DirectoryIteratorException ex) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Folder cannot be read");
        }
        Comparator<Path> byName = Comparator.comparing(
                p -> p.getFileName().toString(), PhotoService::naturalCompare);
        folders.sort(byName);
        images.sort(byName);
        return new Scan(folders, images, imageBytes);
    }

    /** First few photos of a folder, or of the first sub-folders that have some. */
    /** True when the folder, or any folder inside it, holds at least one photo. */
    boolean containsPhotos(Path dir, int depth) {
        if (depth > MAX_DEPTH) {
            return false;
        }
        Scan scan;
        try {
            scan = scan(dir);
        } catch (ResponseStatusException ex) {
            return false; // a folder that cannot be read has no photos to show
        }
        if (!scan.images.isEmpty()) {
            return true;
        }
        for (Path folder : scan.folders) {
            if (containsPhotos(folder, depth + 1)) {
                return true;
            }
        }
        return false;
    }

    List<CoverDTO> covers(String collectionId, Path root, String rel) {
        return covers(collectionId, root, rel, null);
    }

    /** {@code known} is the folder's listing when the caller already has it (saves a second look). */
    List<CoverDTO> covers(String collectionId, Path root, String rel, Scan known) {
        Path start = rel.isEmpty() ? root : root.resolve(rel.replace('/', java.io.File.separatorChar));
        List<CoverDTO> out = new ArrayList<>();
        int[] visited = {0};
        collectCovers(collectionId, root, start, out, visited, known);
        return out;
    }

    private Scan scanOrNull(Path dir) {
        try {
            return scan(dir);
        } catch (ResponseStatusException ex) {
            return null;
        }
    }

    /** True when this listing, or any folder inside it, holds a photo. */
    private boolean hasPhotos(Scan listing) {
        if (!listing.images.isEmpty()) {
            return true;
        }
        for (Path folder : listing.folders) {
            if (containsPhotos(folder, 1)) {
                return true;
            }
        }
        return false;
    }

    private void collectCovers(String collectionId, Path root, Path dir, List<CoverDTO> out, int[] visited,
            Scan known) {
        if (out.size() >= COVERS || visited[0]++ > COVER_SEARCH_LIMIT) {
            return;
        }
        Scan scan = known;
        if (scan == null) {
            try {
                scan = scan(dir);
            } catch (ResponseStatusException ex) {
                return;
            }
        }
        String rel = relative(root, dir);
        for (Path image : scan.images) {
            if (out.size() >= COVERS) {
                return;
            }
            if (dimensions(image)[0] <= 0) {
                continue; // unreadable file: not a good cover
            }
            out.add(new CoverDTO(collectionId, rel, encode(image.getFileName().toString())));
        }
        for (Path folder : scan.folders) {
            collectCovers(collectionId, root, folder, out, visited, null);
            if (out.size() >= COVERS) {
                return;
            }
        }
    }

    // ---- path safety ----

    PhotoCollection collection(String id) {
        if (!currentUser.maySeePhotoCollection(id)) {
            throw notFound("Collection not found");
        }
        return collections.findById(id).orElseThrow(() -> notFound("Collection not found"));
    }

    Path realRoot(PhotoCollection collection) {
        try {
            return Paths.get(collection.getFolder()).toRealPath();
        } catch (IOException | RuntimeException ex) {
            // Answered exactly like a collection that does not exist, so nothing hints at it.
            throw notFound("Collection not found");
        }
    }

    private Path existingFolder(String folder) {
        if (folder == null || folder.isBlank()) {
            throw bad("Choose a folder");
        }
        Path path;
        try {
            path = Paths.get(folder.trim()).toAbsolutePath().normalize();
        } catch (RuntimeException ex) {
            throw bad("That folder path is not valid");
        }
        if (!Files.isDirectory(path)) {
            throw bad("That folder does not exist");
        }
        return path;
    }

    private static String folderName(Path path) {
        return path.getFileName() == null ? path.toString() : path.getFileName().toString();
    }

    static final int MAX_DESCRIPTION = 200;

    /** Trims it; empty means none. */
    private static String cleanDescription(String description) {
        String trimmed = description == null ? "" : description.trim();
        if (trimmed.length() > MAX_DESCRIPTION) {
            throw bad("That description is too long (at most " + MAX_DESCRIPTION + " characters)");
        }
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String cleanName(String name) {
        String trimmed = name == null ? "" : name.trim();
        if (trimmed.isEmpty()) {
            throw bad("Enter a name");
        }
        if (trimmed.length() > MAX_NAME) {
            throw bad("That name is too long");
        }
        return trimmed;
    }

    /** Resolves a folder inside the collection, refusing anything that leaves it. */
    Path resolveDir(Path root, String rel) {
        if (rel == null || rel.isBlank()) {
            return root;
        }
        Path dir = inside(root, rel);
        if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) {
            throw notFound("Album not found");
        }
        return dir;
    }

    Path resolveFile(Path dir, String name) {
        if (name == null || name.isBlank() || name.contains("/") || name.contains("\\")
                || name.startsWith(".") || !isImage(name)) {
            throw notFound("Photo not found");
        }
        Path file = inside(dir, name);
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || !Files.isReadable(file)) {
            throw notFound("Photo not found");
        }
        return file;
    }

    private Path inside(Path base, String rel) {
        for (String part : rel.split("/")) {
            if (part.equals("..") || part.startsWith(".") && !part.isEmpty() || part.contains("\\")
                    || part.contains(":")) {
                throw notFound("Not found");
            }
        }
        Path resolved;
        try {
            resolved = base.resolve(rel).normalize();
        } catch (RuntimeException ex) {
            throw notFound("Not found");
        }
        if (!resolved.startsWith(base)) {
            throw notFound("Not found");
        }
        // Every step must be a real folder: a link in the middle of the path (a symbolic link, or
        // a junction on Windows) could otherwise lead out of the collection.
        Path step = base;
        for (String part : rel.split("/")) {
            if (part.isEmpty()) {
                continue;
            }
            step = step.resolve(part);
            if (Files.isSymbolicLink(step)) {
                throw notFound("Not found");
            }
        }
        try {
            if (Files.exists(resolved, LinkOption.NOFOLLOW_LINKS)
                    && !resolved.toRealPath().startsWith(base.toRealPath())) {
                throw notFound("Not found");
            }
        } catch (IOException ex) {
            throw notFound("Not found");
        }
        return resolved;
    }

    String relative(Path root, Path dir) {
        if (dir.equals(root)) {
            return "";
        }
        return root.relativize(dir).toString().replace(java.io.File.separatorChar, '/');
    }

    private List<Crumb> breadcrumb(String rel) {
        List<Crumb> crumbs = new ArrayList<>();
        if (rel.isEmpty()) {
            return crumbs;
        }
        StringBuilder path = new StringBuilder();
        for (String part : rel.split("/")) {
            if (path.length() > 0) {
                path.append('/');
            }
            path.append(part);
            crumbs.add(new Crumb(part, path.toString()));
        }
        return crumbs;
    }

    // ---- file facts ----

    static boolean isImage(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        int dot = lower.lastIndexOf('.');
        return dot >= 0 && EXTENSIONS.contains(lower.substring(dot));
    }

    private static String contentType(Path file) {
        String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
        if (name.endsWith(".png")) return "image/png";
        if (name.endsWith(".webp")) return "image/webp";
        if (name.endsWith(".gif")) return "image/gif";
        if (name.endsWith(".bmp")) return "image/bmp";
        return "image/jpeg";
    }

    static long modified(Path p) {
        try {
            return Files.getLastModifiedTime(p).toMillis();
        } catch (IOException ex) {
            return 0L;
        }
    }

    static long size(Path p) {
        try {
            return Files.size(p);
        } catch (IOException ex) {
            return 0L;
        }
    }

    /** Width and height as the photo is meant to be seen (turned if the camera said so). */
    static int[] dimensions(Path file) {
        try (ImageInputStream in = ImageIO.createImageInputStream(file.toFile())) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
            if (!readers.hasNext()) {
                return new int[]{0, 0};
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(in, true, true);
                int w = reader.getWidth(0);
                int h = reader.getHeight(0);
                return ExifOrientation.swapsAxes(ExifOrientation.read(file))
                        ? new int[]{h, w} : new int[]{w, h};
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException ex) {
            return new int[]{0, 0};
        }
    }

    // ---- thumbnails ----

    /**
     * Deletes cached thumbnails whose photo no longer exists. This only ever touches regular
     * files inside CineBox's own hidden cache folder, and only names that CineBox itself
     * wrote ("photo.jpg.320.jpg"); photos and anything else a person put there are left alone.
     * Best effort: a read-only folder or a busy file is simply skipped.
     */
    private void pruneOrphanThumbnails(Path dir) {
        Path cacheDir = dir.resolve(THUMB_FOLDER);

        if (!Files.isDirectory(cacheDir, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }

        try (Stream<Path> files = Files.list(cacheDir)) {
            for (Path cached : (Iterable<Path>) files::iterator) {
                String original = originalOf(cached.getFileName().toString());

                if (original == null
                        || !Files.isRegularFile(cached, LinkOption.NOFOLLOW_LINKS)
                        || Files.exists(dir.resolve(original), LinkOption.NOFOLLOW_LINKS)) {
                    continue;
                }

                try {
                    Files.deleteIfExists(cached);
                } catch (IOException ex) {
                    // Skip it; it is tried again the next time the album is opened.
                }
            }
        } catch (IOException | RuntimeException ex) {
            // The cache folder could not be read; nothing to clean.
        }
    }

    /** "photo.jpg.320.jpg" gives "photo.jpg"; anything not shaped like our cache files gives null. */
    static String originalOf(String cacheName) {
        if (!cacheName.endsWith(".jpg")) {
            return null;
        }

        String withoutJpg = cacheName.substring(0, cacheName.length() - 4);
        int dot = withoutJpg.lastIndexOf('.');

        if (dot <= 0) {
            return null;
        }

        try {
            if (!THUMB_SIZES.contains(Integer.parseInt(withoutJpg.substring(dot + 1)))) {
                return null;
            }
        } catch (NumberFormatException ex) {
            return null;
        }

        String original = withoutJpg.substring(0, dot);

        return original.isEmpty() || original.contains("/") || original.contains("\\")
                ? null
                : original;
    }


    byte[] thumbnail(Path dir, Path file, int target) {
        String name = file.getFileName().toString();
        Path cacheDir = dir.resolve(THUMB_FOLDER);
        Path cached = cacheDir.resolve(name + "." + target + ".jpg");
        try {
            if (Files.isRegularFile(cached, LinkOption.NOFOLLOW_LINKS)
                    && modified(cached) >= modified(file) && Files.size(cached) > 0) {
                return Files.readAllBytes(cached);
            }
        } catch (IOException ex) {
            // fall through and rebuild
        }
        byte[] bytes = render(file, target);
        if (Files.isSymbolicLink(cacheDir)) {
            return bytes; // never write through a link that could lead out of the photo folder
        }
        Path tmp = null;
        try {
            Files.createDirectories(cacheDir);
            tmp = Files.createTempFile(cacheDir, "t", ".tmp");
            Files.write(tmp, bytes);
            Files.move(tmp, cached, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            tmp = null;
        } catch (IOException | RuntimeException ex) {
            // Read-only folder: serve the thumbnail without caching it.
        } finally {
            if (tmp != null) {
                try {
                    Files.deleteIfExists(tmp); // the temporary file this method just created
                } catch (IOException ignored) {
                    // left for the next run
                }
            }
        }
        return bytes;
    }

    private byte[] render(Path file, int target) {
        try (ImageInputStream in = ImageIO.createImageInputStream(file.toFile())) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
            if (!readers.hasNext()) {
                throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Unsupported image");
            }
            ImageReader reader = readers.next();
            BufferedImage src;
            try {
                reader.setInput(in, true, true);
                if ((long) reader.getWidth(0) * reader.getHeight(0) > MAX_PIXELS) {
                    throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "This photo is too large to preview");
                }
                int longEdge = Math.max(reader.getWidth(0), reader.getHeight(0));
                ImageReadParam param = reader.getDefaultReadParam();
                int step = Math.max(1, longEdge / (target * 2));
                if (step > 1) {
                    param.setSourceSubsampling(step, step, 0, 0);
                }
                src = reader.read(0, param);
            } finally {
                reader.dispose();
            }
            src = ExifOrientation.apply(src, ExifOrientation.read(file));
            return encodeJpeg(scaled(src, target));
        } catch (IOException | RuntimeException ex) {
            if (ex instanceof ResponseStatusException status) {
                throw status;
            }
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "This photo cannot be read");
        }
    }

    private static BufferedImage scaled(BufferedImage src, int target) {
        int w = src.getWidth();
        int h = src.getHeight();
        double ratio = Math.min(1.0, (double) target / Math.max(w, h));
        int nw = Math.max(1, (int) Math.round(w * ratio));
        int nh = Math.max(1, (int) Math.round(h * ratio));
        BufferedImage out = new BufferedImage(nw, nh, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        try {
            g.setColor(new Color(0x14, 0x14, 0x13));
            g.fillRect(0, 0, nw, nh);
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.drawImage(src, 0, 0, nw, nh, null);
        } finally {
            g.dispose();
        }
        return out;
    }

    private static byte[] encodeJpeg(BufferedImage image) throws IOException {
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        ImageWriteParam param = writer.getDefaultWriteParam();
        param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
        param.setCompressionQuality(0.82f);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ImageOutputStream out = ImageIO.createImageOutputStream(bytes)) {
            writer.setOutput(out);
            writer.write(null, new IIOImage(image, null, null), param);
        } finally {
            writer.dispose();
        }
        return bytes.toByteArray();
    }

    // ---- small helpers ----

    static String encode(String filename) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(filename.getBytes(StandardCharsets.UTF_8));
    }

    static String decode(String id) {
        try {
            return new String(Base64.getUrlDecoder().decode(id), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException ex) {
            throw notFound("Photo not found");
        }
    }

    /** Orders "photo2" before "photo10". */
    static int naturalCompare(String a, String b) {
        int i = 0;
        int j = 0;
        while (i < a.length() && j < b.length()) {
            char x = a.charAt(i);
            char y = b.charAt(j);
            if (Character.isDigit(x) && Character.isDigit(y)) {
                int si = i;
                int sj = j;
                while (i < a.length() && Character.isDigit(a.charAt(i))) i++;
                while (j < b.length() && Character.isDigit(b.charAt(j))) j++;
                String na = a.substring(si, i).replaceFirst("^0+(?=.)", "");
                String nb = b.substring(sj, j).replaceFirst("^0+(?=.)", "");
                int c = na.length() != nb.length() ? Integer.compare(na.length(), nb.length()) : na.compareTo(nb);
                if (c != 0) return c;
            } else {
                int c = Character.compare(Character.toLowerCase(x), Character.toLowerCase(y));
                if (c != 0) return c;
                i++;
                j++;
            }
        }
        return Integer.compare(a.length() - i, b.length() - j);
    }

    private static ResponseStatusException notFound(String message) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, message);
    }

    private static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
