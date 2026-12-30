package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.dto.AssistantDtos.ChatResponse;
import com.webvideoplayer.player.dto.AssistantDtos.ImportCandidate;
import com.webvideoplayer.player.dto.AssistantDtos.ImportPlan;
import com.webvideoplayer.player.entities.Collection;
import com.webvideoplayer.player.entities.MediaItem;
import com.webvideoplayer.player.repositories.MediaItemRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A subtitle file named by its path in Knox. Nothing here asks the AI service anything: the
 * film is found among the titles on this computer, and the file is only copied once the
 * person confirms. The original stays where it is.
 */
@Service
@RequiredArgsConstructor
public class SubtitleImportService {

    private static final int OFFERED = 5;
    private static final int MAX_BYTES = 5 * 1024 * 1024;
    private static final long MINUTES_TO_CONFIRM = 10;

    private record Pending(Path file, List<String> mediaItemIds, Instant expires) {
    }

    private final MediaItemRepository mediaItems;
    private final SubtitleService subtitles;
    private final Map<String, Pending> pending = new ConcurrentHashMap<>();

    /**
     * @param words the message with the path taken out
     */
    public ChatResponse prepare(String path, String words, List<Collection> collections) {
        Path file;
        try {
            file = Path.of(path).toAbsolutePath().normalize();
        } catch (InvalidPathException e) {
            return say("That doesn't look like a file path.");
        }
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || !Files.isReadable(file)) {
            return say("I can't find a subtitle file at that path.");
        }

        String name = file.getFileName().toString();
        String said = plain(words);
        String fromName = plain(name);
        List<MediaItem> matches = new ArrayList<>();
        for (Collection collection : collections) {
            for (MediaItem item : mediaItems.findByCollection_IdOrderByTitleAsc(collection.getId())) {
                String title = plain(item.getTitle());
                if (!title.isBlank() && (said.contains(title) || fromName.contains(title))) {
                    matches.add(item);
                }
            }
        }
        if (matches.isEmpty()) {
            return say("I couldn't tell which film that is for. Send the path again with the film's "
                    + "title, or attach the file with the paperclip and pick the film.");
        }
        // The longest title is the closest: "Heat 2" before "Heat".
        matches.sort(Comparator.comparingInt((MediaItem item) -> item.getTitle().length()).reversed());
        List<MediaItem> offered = matches.subList(0, Math.min(OFFERED, matches.size()));

        Instant now = Instant.now();
        pending.values().removeIf(one -> one.expires().isBefore(now));
        String token = UUID.randomUUID().toString();
        pending.put(token, new Pending(file, offered.stream().map(MediaItem::getId).toList(),
                now.plusSeconds(MINUTES_TO_CONFIRM * 60)));

        List<ImportCandidate> candidates = offered.stream()
                .map(item -> new ImportCandidate(item.getId(), item.getTitle(), null, "", false))
                .toList();
        return new ChatResponse("I'll copy this subtitle file beside the film you pick.", List.of(),
                "SUBTITLE_CONFIRM", null, List.of(), new ImportPlan(token, name, "", candidates));
    }

    public ChatResponse confirm(String token, String mediaItemId, String language) {
        Pending wanted = token == null ? null : pending.remove(token);
        if (wanted == null || wanted.expires().isBefore(Instant.now())) {
            throw new ResponseStatusException(HttpStatus.GONE, "That request has expired. Send the path again.");
        }
        if (mediaItemId == null || !wanted.mediaItemIds().contains(mediaItemId)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Pick one of the films offered.");
        }
        byte[] bytes;
        try {
            if (!Files.isRegularFile(wanted.file(), LinkOption.NOFOLLOW_LINKS)) {
                return say("That file is no longer there.");
            }
            try (InputStream stream = Files.newInputStream(wanted.file())) {
                bytes = stream.readNBytes(MAX_BYTES + 1);
            }
        } catch (IOException e) {
            return say("I couldn't read that file.");
        }
        try {
            SubtitleService.Track track = subtitles.add(mediaItemId, wanted.file().getFileName().toString(),
                    bytes, language == null || language.isBlank() ? null : language);
            return say("Done. Added " + track.label() + ". Your original file is where it was.");
        } catch (ResponseStatusException e) {
            return say(e.getReason());
        }
    }

    private static ChatResponse say(String reply) {
        return new ChatResponse(reply, List.of());
    }

    /* Lower case words only, padded so that a title matches whole words. */
    private static String plain(String text) {
        if (text == null) {
            return "";
        }
        String words = text.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ").strip();
        return words.isEmpty() ? "" : " " + words + " ";
    }
}
