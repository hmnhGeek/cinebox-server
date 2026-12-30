package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.entities.MediaItem;
import com.webvideoplayer.player.repositories.MediaItemRepository;
import com.webvideoplayer.player.utils.FfmpegExecutables;
import com.webvideoplayer.player.utils.PreviewFiles;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * Subtitle files kept beside a video. They are found when asked for and converted to WebVTT
 * in memory. The only thing ever written is a new file for an added subtitle; no existing
 * file is changed, replaced or removed.
 */
@Service
public class SubtitleService {

    private static final Map<String, String> FORMATS =
            Map.of("srt", "srt", "vtt", "webvtt", "ass", "ass", "ssa", "ass");
    private static final Set<String> SUBTITLE_FOLDERS = Set.of("subs", "subtitles");
    private static final Set<String> VIDEOS = MovieImportService.VIDEO_EXTENSIONS;
    private static final int MAX_BYTES = 5 * 1024 * 1024;
    private static final int MAX_TRACKS = 60;
    private static final int REMEMBERED = 50;
    private static final int SECONDS_TO_WAIT = 20;

    /** Turns one subtitle text into WebVTT; an empty result means it could not be read. */
    interface Converter {
        byte[] convert(byte[] utf8, String format) throws IOException, InterruptedException;
    }

    /** The video's own file and the collection folder it must stay inside. */
    private record Video(Path root, Path file) {
    }

    public record Track(String id, String label, String language, boolean forced) {
    }

    private record Found(Track track, Path file, String format) {
    }

    private final MediaItemRepository mediaItems;
    private final Converter converter;
    private final Semaphore running = new Semaphore(3, true);

    private final Map<String, byte[]> recent = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, byte[]> eldest) {
            return size() > REMEMBERED;
        }
    };

    @Autowired
    public SubtitleService(MediaItemRepository mediaItems) {
        this(mediaItems, SubtitleService::ffmpeg);
    }

    SubtitleService(MediaItemRepository mediaItems, Converter converter) {
        this.mediaItems = mediaItems;
        this.converter = converter;
    }

    public List<Track> tracks(String mediaItemId) {
        return find(video(mediaItemId)).stream().map(Found::track).toList();
    }

    /** One track as WebVTT. The id is only ever matched against what is found now. */
    public byte[] webVtt(String mediaItemId, String trackId) {
        Found found = find(video(mediaItemId)).stream()
                .filter(one -> one.track().id().equals(trackId))
                .findFirst()
                .orElseThrow(() -> notFound("No such subtitle."));
        try {
            if (Files.size(found.file()) > MAX_BYTES) {
                throw unreadable();
            }
            String key = found.file() + "|" + Files.getLastModifiedTime(found.file()).toMillis()
                    + "|" + Files.size(found.file());
            synchronized (recent) {
                byte[] known = recent.get(key);
                if (known != null) {
                    return known;
                }
            }
            byte[] text = decode(Files.readAllBytes(found.file())).getBytes(StandardCharsets.UTF_8);
            byte[] converted = convert(text, found.format());
            if (converted.length == 0) {
                throw unreadable();
            }
            synchronized (recent) {
                recent.put(key, converted);
            }
            return converted;
        } catch (IOException e) {
            throw unreadable();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw unreadable();
        }
    }

    /**
     * Saves a subtitle beside the video, named after it, and returns it as a track. The bytes are
     * kept as they came. A name already taken gets a number; nothing is ever replaced.
     *
     * @param language two-letter code, or null when not known
     */
    public Track add(String mediaItemId, String fileName, byte[] bytes, String language) {
        String extension = extension(fileName == null ? "" : fileName);
        String format = FORMATS.get(extension);
        if (format == null) {
            throw invalid("Choose a .srt, .vtt, .ass or .ssa subtitle file.");
        }
        if (bytes.length == 0 || bytes.length > MAX_BYTES) {
            throw invalid("That file is empty or larger than 5 MB.");
        }
        if (language != null && !SubtitleNames.isLanguage(language)) {
            throw invalid("That language isn't known.");
        }
        Video video = video(mediaItemId);
        requireCues(bytes, format);

        Path folder = video.file().getParent();
        String base = stem(video.file().getFileName().toString()) + (language == null ? "" : "." + language);
        Path target = null;
        for (int number = 1; number <= MAX_TRACKS && target == null; number++) {
            Path wanted = folder.resolve(base + (number == 1 ? "" : "." + number) + "." + extension);
            try {
                // Fails if the name is taken, so an existing file can never be written over.
                target = Files.createFile(wanted);
            } catch (FileAlreadyExistsException e) {
                // Try the next number.
            } catch (IOException e) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "CineBox couldn't create a file in the video's folder.");
            }
        }
        if (target == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This video already has too many subtitle files.");
        }
        try {
            Files.write(target, bytes);
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "The subtitle file couldn't be written completely. Check the video's folder.");
        }
        Path written = target;
        return find(video).stream()
                .filter(one -> one.file().equals(written))
                .map(Found::track)
                .findFirst()
                .orElseThrow(() -> unreadable());
    }

    /* Refuses anything that is not a subtitle file, before a byte of it is saved. */
    private void requireCues(byte[] bytes, String format) {
        try {
            byte[] converted = convert(decode(bytes).getBytes(StandardCharsets.UTF_8), format);
            if (!new String(converted, StandardCharsets.UTF_8).contains("-->")) {
                throw invalid("No subtitle lines were found in that file.");
            }
        } catch (IOException e) {
            throw unreadable();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw unreadable();
        }
    }

    private byte[] convert(byte[] text, String format) throws IOException, InterruptedException {
        if (!running.tryAcquire(SECONDS_TO_WAIT, TimeUnit.SECONDS)) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "CineBox is busy. Try again.");
        }
        try {
            return converter.convert(text, format);
        } finally {
            running.release();
        }
    }

    private Video video(String mediaItemId) {
        MediaItem item = mediaItems.findWithCollection(mediaItemId)
                .orElseThrow(() -> notFound("Media item not found."));
        Path root = Paths.get(item.getCollection().getFolder()).toAbsolutePath().normalize();
        Path file = root.resolve(item.getRelativePath()).normalize();
        if (!file.startsWith(root) || !Files.isRegularFile(file)) {
            throw notFound("Video file not found.");
        }
        return new Video(root, file);
    }

    /*
     * Beside the video, and in a "Subs" or "Subtitles" folder there. A subtitle named after the
     * video belongs to it; in a folder that holds only this video, so does any other.
     */
    private static List<Found> find(Video video) {
        Path folder = video.file().getParent();
        String stem = stem(video.file().getFileName().toString()).toLowerCase(Locale.ROOT);
        List<Found> found = new ArrayList<>();
        try {
            Path realRoot = video.root().toRealPath();
            List<Path> beside = list(folder);
            boolean alone = !folder.equals(video.root()) && beside.stream()
                    .filter(path -> Files.isRegularFile(path) && !PreviewFiles.PREVIEW_NAME
                            .equalsIgnoreCase(path.getFileName().toString()))
                    .filter(path -> isVideo(path.getFileName().toString()))
                    .count() == 1;
            List<Path> candidates = new ArrayList<>(beside);
            for (Path path : beside) {
                if (SUBTITLE_FOLDERS.contains(path.getFileName().toString().toLowerCase(Locale.ROOT))
                        && Files.isDirectory(path)) {
                    candidates.addAll(list(path));
                }
            }
            for (Path path : candidates) {
                String name = path.getFileName().toString();
                String format = FORMATS.get(extension(name));
                if (format == null || name.startsWith(".") || !Files.isRegularFile(path)
                        || !path.toRealPath().startsWith(realRoot)) {
                    continue;
                }
                String own = stem(name);
                String lower = own.toLowerCase(Locale.ROOT);
                boolean named = lower.equals(stem) || lower.startsWith(stem + ".");
                if (!named && !alone) {
                    continue;
                }
                String described = named ? own.substring(Math.min(own.length(), stem.length())) : own;
                String key = folder.relativize(path).toString().replace('\\', '/');
                found.add(new Found(SubtitleNames.describe(id(key), described, extension(name)), path, format));
            }
        } catch (IOException e) {
            // Subtitles are an extra: a folder that cannot be read simply has none.
            return List.of();
        }
        found.sort(Comparator.comparing((Found one) -> one.track().forced())
                .thenComparing(one -> one.track().label(), String.CASE_INSENSITIVE_ORDER)
                .thenComparing(one -> one.track().id()));
        return found.size() > MAX_TRACKS ? found.subList(0, MAX_TRACKS) : found;
    }

    private static List<Path> list(Path folder) throws IOException {
        List<Path> paths = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(folder)) {
            stream.forEach(paths::add);
        }
        return paths;
    }

    private static boolean isVideo(String name) {
        String extension = extension(name);
        return !extension.isEmpty() && VIDEOS.contains("." + extension);
    }

    private static String extension(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private static String stem(String name) {
        int dot = name.lastIndexOf('.');
        return dot <= 0 ? name : name.substring(0, dot);
    }

    private static String id(String key) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 8);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /* Older subtitle files are often not UTF-8; Windows-1252 is what most of those are. */
    static String decode(byte[] bytes) {
        if (startsWith(bytes, 0xEF, 0xBB, 0xBF)) {
            return new String(bytes, 3, bytes.length - 3, StandardCharsets.UTF_8);
        }
        if (startsWith(bytes, 0xFF, 0xFE)) {
            return new String(bytes, 2, bytes.length - 2, StandardCharsets.UTF_16LE);
        }
        if (startsWith(bytes, 0xFE, 0xFF)) {
            return new String(bytes, 2, bytes.length - 2, StandardCharsets.UTF_16BE);
        }
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
        } catch (CharacterCodingException e) {
            return new String(bytes, Charset.forName("windows-1252"));
        }
    }

    private static boolean startsWith(byte[] bytes, int... prefix) {
        if (bytes.length < prefix.length) {
            return false;
        }
        for (int i = 0; i < prefix.length; i++) {
            if ((bytes[i] & 0xFF) != prefix[i]) {
                return false;
            }
        }
        return true;
    }

    /* The text goes in and the WebVTT comes out through pipes, so nothing touches the disk. */
    static byte[] ffmpeg(byte[] utf8, String format) throws IOException, InterruptedException {
        Process process = new ProcessBuilder(FfmpegExecutables.ffmpeg(), "-v", "error",
                "-f", format, "-i", "pipe:0", "-f", "webvtt", "pipe:1")
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start();
        CompletableFuture.runAsync(() -> {
            try (OutputStream input = process.getOutputStream()) {
                input.write(utf8);
            } catch (IOException ignored) {
                // FFmpeg gave up on the text; its exit code says so.
            }
        });
        CompletableFuture<byte[]> output = CompletableFuture.supplyAsync(() -> {
            try (InputStream stream = process.getInputStream()) {
                return stream.readNBytes(MAX_BYTES);
            } catch (IOException e) {
                return new byte[0];
            }
        });
        try {
            if (!process.waitFor(SECONDS_TO_WAIT, TimeUnit.SECONDS) || process.exitValue() != 0) {
                return new byte[0];
            }
            return output.join();
        } finally {
            process.destroyForcibly();
        }
    }

    private static ResponseStatusException notFound(String message) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, message);
    }

    private static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private static ResponseStatusException unreadable() {
        return new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "That subtitle file couldn't be read.");
    }
}
