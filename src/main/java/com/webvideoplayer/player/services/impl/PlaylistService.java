package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.auth.CurrentUser;
import com.webvideoplayer.player.dto.PlaylistCoverPickDTO;
import com.webvideoplayer.player.dto.PlaylistDTO;
import com.webvideoplayer.player.dto.PlaylistEntryDTO;
import com.webvideoplayer.player.dto.PlaylistSummaryDTO;
import com.webvideoplayer.player.entities.MediaItem;
import com.webvideoplayer.player.entities.MediaMetadata;
import com.webvideoplayer.player.entities.Playlist;
import com.webvideoplayer.player.entities.PlaylistItem;
import com.webvideoplayer.player.repositories.MediaItemRepository;
import com.webvideoplayer.player.repositories.MediaMetadataRepository;
import com.webvideoplayer.player.repositories.PlaylistItemRepository;
import com.webvideoplayer.player.repositories.PlaylistRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Playlists: each account's own named lists of films and videos.
 *
 * <p>Only database rows are stored; movie files and folders are never touched. Entries whose
 * collection is unavailable or no longer shared with the viewer are left out of what is shown but
 * stay in the playlist, so they return when the collection does. A playlist with titles of which
 * none can be shown is treated as not existing until one can be: even its name stays unseen.
 */
@Service
@RequiredArgsConstructor
@Transactional
public class PlaylistService {

    private static final String THUMBNAIL_URL = "/api/v1/collections/thumbnail?mediaItemId=";
    private static final String POSTER_URL = "/api/v1/collections/poster?mediaItemId=";
    private static final int COVERS = 4;
    private static final int NAME_LENGTH = 80;
    private static final int DESCRIPTION_LENGTH = 500;
    private static final int STORY_LENGTH = 5000;
    private static final int STORY_TITLE_LENGTH = 100;
    private static final int STORY_TAGLINE_LENGTH = 300;
    private static final Set<String> STORY_MOODS =
            Set.of("mystery", "golden", "scifi", "adventure", "nostalgia");

    private final PlaylistRepository playlists;
    private final PlaylistItemRepository entries;
    private final MediaItemRepository mediaItems;
    private final MediaMetadataRepository mediaMetadata;
    private final CollectionService collectionService;
    private final CurrentUser currentUser;
    private final GalleryService gallery;

    @Transactional(readOnly = true)
    public List<PlaylistSummaryDTO> list() {
        Set<String> available = available();
        List<Playlist> newestFirst = playlists.findByOwnerIdOrderByCreatedAtDesc(currentUser.id());

        // Covers are given out oldest first, so a new playlist never changes an older one's.
        // Covers people chose are set aside before any are given out.
        Set<String> taken = new HashSet<>();
        Map<Playlist, List<MediaItem>> visible = new IdentityHashMap<>();
        for (Playlist playlist : newestFirst) {
            List<MediaItem> all = items(playlist.getId());
            List<MediaItem> shown = only(all, available);
            if (!hidden(all, shown)) {
                visible.put(playlist, shown);
                chosen(playlist, shown).stream().findFirst()
                        .ifPresent(pick -> taken.add(urlOf(pick, shown)));
            }
        }
        Map<Playlist, PlaylistSummaryDTO> shownAs = new IdentityHashMap<>();
        for (int i = newestFirst.size() - 1; i >= 0; i--) {
            Playlist playlist = newestFirst.get(i);
            if (visible.containsKey(playlist)) {
                shownAs.put(playlist, summary(playlist, visible.get(playlist), taken));
            }
        }

        // Starred first, the latest star leading; the sort keeps the rest as they were.
        return newestFirst.stream()
                .filter(shownAs::containsKey)
                .sorted(Comparator.comparing(Playlist::getStarredAt,
                        Comparator.nullsLast(Comparator.reverseOrder())))
                .map(shownAs::get)
                .toList();
    }

    @Transactional(readOnly = true)
    public PlaylistDTO get(String playlistId) {
        Playlist playlist = own(playlistId);
        List<MediaItem> items = only(items(playlistId), available());

        Map<String, MediaMetadata> details = mediaMetadata
                .findAllByMediaItem_IdIn(items.stream().map(MediaItem::getId).toList())
                .stream()
                .collect(Collectors.toMap(m -> m.getMediaItem().getId(), Function.identity(),
                        (first, second) -> first));

        return new PlaylistDTO(playlist.getId(), playlist.getName(), playlist.getDescription(),
                playlist.getStarredAt() != null, playlist.getStoryTitle(), playlist.getStoryTagline(), playlist.getStory(), playlist.getStoryMood(), items.stream()
                .map(item -> new PlaylistEntryDTO(
                        item.getId(),
                        item.getCollection().getId(),
                        item.getTitle(),
                        details.containsKey(item.getId()) ? details.get(item.getId()).getYear() : null,
                        posterOf(item),
                        !item.getCollection().kind().hasFolderPerMovie()))
                .toList());
    }

    public PlaylistSummaryDTO create(String name, String description) {
        Playlist playlist = new Playlist();
        playlist.setOwnerId(currentUser.id());
        playlist.setName(cleaned(name));
        playlist.setDescription(cleanedDescription(description));
        return summary(playlists.save(playlist), List.of(), new HashSet<>());
    }

    public PlaylistSummaryDTO update(String playlistId, String name, String description) {
        Playlist playlist = own(playlistId);
        playlist.setName(cleaned(name));
        playlist.setDescription(cleanedDescription(description));
        return summary(playlist, only(items(playlistId), available()), new HashSet<>());
    }

    /** No pictures goes back to the ones CineBox picks. */
    public void setCover(String playlistId, List<PlaylistCoverPickDTO> picks) {
        Playlist playlist = own(playlistId);
        if (picks == null || picks.isEmpty()) {
            playlist.setCoverPicks(null);
            return;
        }
        if (picks.size() > COVERS || new HashSet<>(picks).size() != picks.size()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Choose up to " + COVERS + " different pictures.");
        }
        List<MediaItem> shown = only(items(playlistId), available());
        StringBuilder lines = new StringBuilder();
        for (PlaylistCoverPickDTO pick : picks) {
            MediaItem item = shown.stream()
                    .filter(entry -> entry.getId().equals(pick.mediaItemId()))
                    .findFirst()
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                            "That title is not in this playlist."));
            if (pick.imageId() != null) {
                // Refuses anything that is not a picture in that title's own gallery.
                gallery.getGalleryImage(item.getCollection().getId(), item.getId(), pick.imageId());
            }
            lines.append(item.getId()).append(':')
                    .append(pick.imageId() == null ? "" : pick.imageId()).append('\n');
        }
        playlist.setCoverPicks(lines.toString());
    }

    /** Starring one that already has a star leaves its place in the row alone. */
    public void setStar(String playlistId, boolean starred) {
        Playlist playlist = own(playlistId);
        if (!starred) {
            playlist.setStarredAt(null);
        } else if (playlist.getStarredAt() == null) {
            playlist.setStarredAt(Instant.now());
        }
    }

    /** A blank story removes it, and its title, tagline and mood with it. */
    public void saveStory(String playlistId, String title, String tagline, String story, String mood) {
        Playlist playlist = own(playlistId);
        // Browsers count a line break as one character; some send two.
        String text = story == null ? "" : story.replace("\r\n", "\n").strip();
        if (text.length() > STORY_LENGTH) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Keep the story to " + STORY_LENGTH + " characters.");
        }
        String name = title == null ? "" : title.strip();
        if (!text.isEmpty() && name.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Give the story a title.");
        }
        if (name.length() > STORY_TITLE_LENGTH) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Keep the story title to " + STORY_TITLE_LENGTH + " characters.");
        }
        String line = tagline == null ? "" : tagline.strip();
        if (line.length() > STORY_TAGLINE_LENGTH) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Keep the tagline to " + STORY_TAGLINE_LENGTH + " characters.");
        }
        if (!text.isEmpty() && (mood == null || !STORY_MOODS.contains(mood))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Choose a mood for the story.");
        }
        playlist.setStory(text.isEmpty() ? null : text);
        playlist.setStoryTitle(text.isEmpty() ? null : name);
        playlist.setStoryTagline(text.isEmpty() || line.isEmpty() ? null : line);
        playlist.setStoryMood(text.isEmpty() ? null : mood);
    }

    public void delete(String playlistId) {
        Playlist playlist = own(playlistId);
        entries.deleteByPlaylist_Id(playlistId);
        playlists.delete(playlist);
    }

    /** Ids of the viewer's playlists that hold this item, for the "Add to playlist" ticks. */
    @Transactional(readOnly = true)
    public List<String> holding(String mediaItemId) {
        return entries.findPlaylistIdsHolding(currentUser.id(), mediaItemId);
    }

    /** Adding something already there changes nothing. */
    public void add(String playlistId, String mediaItemId) {
        Playlist playlist = own(playlistId);
        MediaItem item = mediaItems.findById(mediaItemId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "Media item not found."));

        if (!entries.existsByPlaylist_IdAndMediaItem_Id(playlistId, mediaItemId)) {
            PlaylistItem entry = new PlaylistItem();
            entry.setPlaylist(playlist);
            entry.setMediaItem(item);
            entries.save(entry);
        }
    }

    public void remove(String playlistId, String mediaItemId) {
        own(playlistId);
        entries.deleteByPlaylist_IdAndMediaItem_Id(playlistId, mediaItemId);
    }

    /** Someone else's playlist, or a hidden one, looks exactly like one that does not exist. */
    private Playlist own(String playlistId) {
        return playlists.findByIdAndOwnerId(playlistId, currentUser.id())
                .filter(playlist -> {
                    List<MediaItem> all = items(playlistId);
                    return !hidden(all, only(all, available()));
                })
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "Playlist not found."));
    }

    private Set<String> available() {
        return new HashSet<>(collectionService.getAvailableCollectionIds());
    }

    private List<MediaItem> items(String playlistId) {
        return entries.findByPlaylist_IdOrderByAddedAtAsc(playlistId).stream()
                .map(PlaylistItem::getMediaItem)
                .toList();
    }

    private static List<MediaItem> only(List<MediaItem> items, Set<String> available) {
        return items.stream()
                .filter(item -> available.contains(item.getCollection().getId()))
                .toList();
    }

    /** It has titles and none may be shown. An empty playlist is never hidden. */
    private static boolean hidden(List<MediaItem> all, List<MediaItem> shown) {
        return !all.isEmpty() && shown.isEmpty();
    }

    /**
     * The card shows the chosen pictures, then titles picked by an order that differs from
     * playlist to playlist and stays the same between visits. A lead picture another playlist
     * has taken is passed over.
     */
    private PlaylistSummaryDTO summary(Playlist playlist, List<MediaItem> items,
                                              Set<String> taken) {
        List<PlaylistCoverPickDTO> chosen = chosen(playlist, items);
        List<String> pictures = new ArrayList<>(chosen.stream()
                .map(pick -> urlOf(pick, items))
                .toList());
        Set<String> picked = chosen.stream()
                .map(PlaylistCoverPickDTO::mediaItemId)
                .collect(Collectors.toSet());
        List<String> others = items.stream()
                .filter(item -> !picked.contains(item.getId()))
                .sorted(Comparator.comparing((MediaItem item) -> shuffleKey(playlist, item)))
                .map(PlaylistService::posterOf)
                .collect(Collectors.toCollection(ArrayList::new));
        if (pictures.isEmpty()) {
            others.stream()
                    .filter(url -> !taken.contains(url))
                    .findFirst()
                    .ifPresent(lead -> {
                        others.remove(lead);
                        others.add(0, lead);
                    });
        }
        others.stream().limit(Math.max(0, COVERS - pictures.size())).forEach(pictures::add);
        if (!pictures.isEmpty()) {
            taken.add(pictures.get(0));
        }
        return new PlaylistSummaryDTO(playlist.getId(), playlist.getName(), items.size(),
                List.copyOf(pictures), playlist.getStarredAt() != null,
                playlist.getStory() != null, chosen);
    }

    /** A digest, so playlists holding the same titles still get unrelated orders. */
    private static UUID shuffleKey(Playlist playlist, MediaItem item) {
        return UUID.nameUUIDFromBytes(
                (playlist.getId() + item.getId()).getBytes(StandardCharsets.UTF_8));
    }

    /** The chosen pictures whose titles are still in the playlist and can be shown. */
    private List<PlaylistCoverPickDTO> chosen(Playlist playlist, List<MediaItem> items) {
        if (playlist.getCoverPicks() == null) {
            return List.of();
        }
        Set<String> held = items.stream().map(MediaItem::getId).collect(Collectors.toSet());
        return playlist.getCoverPicks().lines()
                .map(line -> line.split(":", 2))
                .filter(parts -> held.contains(parts[0]))
                // A picture from an album this viewer may not see is left out.
                .filter(parts -> !com.webvideoplayer.player.photos.LinkedAlbumService.isLinkedImage(parts[1])
                        || gallery.canShow(parts[0], parts[1]))
                .map(parts -> new PlaylistCoverPickDTO(parts[0],
                        parts[1].isEmpty() ? null : parts[1]))
                .toList();
    }

    private static String urlOf(PlaylistCoverPickDTO pick, List<MediaItem> items) {
        MediaItem item = items.stream()
                .filter(entry -> entry.getId().equals(pick.mediaItemId()))
                .findFirst()
                .orElseThrow();
        return pick.imageId() == null ? posterOf(item)
                : "/api/v1/collections/" + item.getCollection().getId() + "/videos/"
                + item.getId() + "/gallery/" + pick.imageId();
    }

    private static String posterOf(MediaItem item) {
        return (item.getCollection().kind().hasFolderPerMovie() ? POSTER_URL : THUMBNAIL_URL)
                + item.getId();
    }

    /** Blank means none. */
    private static String cleanedDescription(String description) {
        String trimmed = description == null ? "" : description.strip();
        if (trimmed.length() > DESCRIPTION_LENGTH) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Keep the description to " + DESCRIPTION_LENGTH + " characters.");
        }
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String cleaned(String name) {
        String trimmed = name == null ? "" : name.strip();
        if (trimmed.isEmpty() || trimmed.length() > NAME_LENGTH) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Give the playlist a name of up to " + NAME_LENGTH + " characters.");
        }
        return trimmed;
    }
}
