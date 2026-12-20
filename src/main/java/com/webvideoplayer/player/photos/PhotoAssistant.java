package com.webvideoplayer.player.photos;

import com.webvideoplayer.player.dto.AssistantDtos.ChatResponse;
import com.webvideoplayer.player.dto.AssistantDtos.PhotoCard;
import com.webvideoplayer.player.dto.AssistantDtos.SlideshowRequest;
import com.webvideoplayer.player.photos.PhotoDtos.AlbumHit;
import com.webvideoplayer.player.photos.PhotoDtos.CollectionDTO;
import com.webvideoplayer.player.photos.PhotoDtos.PhotoSearchDTO;
import com.webvideoplayer.player.photos.PhotoDtos.SubAlbumDTO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Answers Knox's photo requests from this computer. The model has only turned the user's words into
 * a {@link PhotoAsk}; which photos match is decided here, and no photo, album or collection name
 * leaves the machine. Only reachable collections are looked at. The text of the reply names nothing;
 * the names are on the cards.
 */
@Service
@RequiredArgsConstructor
public class PhotoAssistant {

    private static final int MAX_CARDS = 6;
    private static final int SURPRISE_CARDS = 3;
    private static final int ALSO_CARDS = 6;

    private final PhotoService photos;
    private final PhotoSearchService search;

    public ChatResponse answer(PhotoAsk ask) {
        if (ask.count() && ask.terms().isEmpty()) {
            return totals();
        }

        boolean named = !ask.terms().isEmpty();
        List<PhotoCard> cards = named ? matching(ask.terms(), true)
                : ask.surprise() || ask.slideshow() ? surprise()
                : allCollections();

        // Nothing by that name: say so, and still offer somewhere to look.
        boolean missed = named && cards.isEmpty();
        if (missed) {
            cards = allCollections();
        }
        if (ask.slideshow()) {
            cards = playable(cards);
        }
        if (ask.surprise() && !cards.isEmpty()) {
            List<PhotoCard> shuffled = new ArrayList<>(cards);
            Collections.shuffle(shuffled);
            cards = shuffled.stream().limit(ask.slideshow() ? 1 : SURPRISE_CARDS).toList();
        }

        String reply;
        if (cards.isEmpty()) {
            reply = "I couldn't find any photos to show.";
        } else if (missed) {
            reply = "I couldn't find an album by that name. Here's what you have.";
        } else if (ask.count()) {
            // An album inside a matching collection is already in that collection's total.
            List<String> whole = cards.stream().filter(c -> "COLLECTION".equals(c.kind()))
                    .map(PhotoCard::collectionId).toList();
            long total = cards.stream()
                    .filter(c -> "COLLECTION".equals(c.kind()) || !whole.contains(c.collectionId()))
                    .mapToLong(c -> leadingNumber(c.meta()))
                    .sum();
            reply = "The closest matches hold " + plural(total, "photo") + ".";
        } else {
            reply = ask.reply().isBlank() ? "Here's what I found in your photos." : ask.reply();
        }

        SlideshowRequest slideshow = null;
        if (ask.slideshow() && !missed) {
            boolean start = cards.size() == 1 && cards.get(0).slideshow();
            slideshow = new SlideshowRequest(start,
                    PhotoSettingsService.MUSIC_CHOICES.contains(ask.music()) ? ask.music() : "",
                    ask.seconds() != null && PhotoSettingsService.SECONDS_CHOICES.contains(ask.seconds())
                            ? ask.seconds() : null);
        }
        return ChatResponse.photos(reply, cards, slideshow);
    }

    /** For a search of both movies and photos: only album and collection names count here. */
    public List<PhotoCard> alsoMatching(List<String> terms) {
        return matching(terms, false).stream().limit(ALSO_CARDS).toList();
    }

    private ChatResponse totals() {
        List<CollectionDTO> all = photos.listCollections();
        long photoCount = all.stream().mapToLong(CollectionDTO::photoCount).sum();
        long albumCount = all.stream().mapToLong(CollectionDTO::albumCount).sum();
        String reply = all.isEmpty()
                ? "I couldn't find any photos to show."
                : "You have " + plural(photoCount, "photo") + " across " + plural(albumCount, "album")
                        + " in " + plural(all.size(), "collection") + ".";
        return ChatResponse.photos(reply, allCollections(), null);
    }

    private List<PhotoCard> allCollections() {
        return photos.listCollections().stream()
                .limit(MAX_CARDS)
                .map(PhotoAssistant::card)
                .toList();
    }

    /** A few albums picked at random from every collection. */
    private List<PhotoCard> surprise() {
        List<PhotoCard> all = new ArrayList<>();
        for (CollectionDTO collection : photos.listCollections()) {
            all.addAll(albumsOf(card(collection)));
        }
        Collections.shuffle(all);
        return all.stream().limit(SURPRISE_CARDS).toList();
    }

    /** Albums matching more of the words come first. */
    private List<PhotoCard> matching(List<String> terms, boolean fileNames) {
        Map<String, PhotoCard> cards = new LinkedHashMap<>();
        Map<String, Integer> hits = new HashMap<>();
        Map<String, PhotoCard> byFileName = new LinkedHashMap<>();

        for (String term : terms) {
            PhotoSearchDTO found = search.search(term);
            for (var hit : found.collections()) {
                String key = hit.id() + "|";
                cards.putIfAbsent(key, new PhotoCard("COLLECTION", hit.name(),
                        plural(hit.photoCount(), "photo"), hit.id(), "", hit.cover(), false));
                hits.merge(key, 1, Integer::sum);
            }
            for (AlbumHit hit : found.albums()) {
                String key = hit.collectionId() + "|" + hit.path();
                cards.putIfAbsent(key, new PhotoCard("ALBUM", hit.name(),
                        plural(hit.photoCount(), "photo") + " in " + hit.collectionName(),
                        hit.collectionId(), hit.path(), hit.cover(), hit.photoCount() > 0));
                hits.merge(key, 1, Integer::sum);
            }
            for (var hit : found.photos()) {
                byFileName.putIfAbsent(hit.collectionId() + "|" + hit.path(), new PhotoCard("ALBUM",
                        hit.albumName(), "in " + hit.collectionName(), hit.collectionId(), hit.path(),
                        new PhotoDtos.CoverDTO(hit.collectionId(), hit.path(), hit.imageId()), true));
            }
        }
        // Only file names matched: offer the albums those photos are in.
        if (cards.isEmpty() && fileNames) {
            return byFileName.values().stream().limit(MAX_CARDS).toList();
        }
        return cards.entrySet().stream()
                .sorted((a, b) -> hits.get(b.getKey()) - hits.get(a.getKey()))
                .map(Map.Entry::getValue)
                .limit(MAX_CARDS)
                .toList();
    }

    /**
     * A slideshow plays the photos directly in one folder. A collection that only holds albums is
     * therefore replaced by those albums.
     */
    private List<PhotoCard> playable(List<PhotoCard> found) {
        Map<String, PhotoCard> cards = new LinkedHashMap<>();
        found.stream().filter(PhotoCard::slideshow)
                .forEach(c -> cards.put(c.collectionId() + "|" + c.path(), c));

        for (PhotoCard card : found) {
            if (!"COLLECTION".equals(card.kind()) || cards.size() >= MAX_CARDS) {
                continue;
            }
            for (PhotoCard album : albumsOf(card)) {
                if (cards.size() < MAX_CARDS) {
                    cards.putIfAbsent(album.collectionId() + "|" + album.path(), album);
                }
            }
        }
        return cards.isEmpty() ? found : new ArrayList<>(cards.values());
    }

    private List<PhotoCard> albumsOf(PhotoCard collection) {
        List<PhotoCard> albums = new ArrayList<>();
        try {
            var listing = photos.browse(collection.collectionId(), "");
            for (SubAlbumDTO album : listing.albums()) {
                if (album.photoCount() > 0) {
                    albums.add(new PhotoCard("ALBUM", album.name(),
                            plural(album.photoCount(), "photo") + " in " + collection.title(),
                            collection.collectionId(), album.path(),
                            album.covers().isEmpty() ? null : album.covers().get(0), true));
                }
            }
        } catch (ResponseStatusException ex) {
            // Gone since it was listed: leave it out.
        }
        return albums;
    }

    /** Card descriptions start with the photo count; file-name matches have none. */
    private static long leadingNumber(String meta) {
        int end = 0;
        while (end < meta.length() && Character.isDigit(meta.charAt(end))) {
            end++;
        }
        return end == 0 ? 0 : Long.parseLong(meta.substring(0, end));
    }

    private static PhotoCard card(CollectionDTO collection) {
        return new PhotoCard("COLLECTION", collection.name(), plural(collection.photoCount(), "photo"),
                collection.id(), "", collection.covers().isEmpty() ? null : collection.covers().get(0), false);
    }

    private static String plural(long count, String word) {
        return count + " " + word + (count == 1 ? "" : "s");
    }
}
