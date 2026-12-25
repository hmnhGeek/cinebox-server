package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.dto.StudioDetailsDTO;
import com.webvideoplayer.player.entities.Studio;
import com.webvideoplayer.player.entities.StudioBannerPicture;
import com.webvideoplayer.player.repositories.MediaItemRepository;
import com.webvideoplayer.player.repositories.StudioBannerPictureRepository;
import com.webvideoplayer.player.repositories.StudioRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * The user's own banner picture for a studio. It is stored like an actor's
 * backdrop, with the same encryption and checks, as hero.cbx in a folder named
 * by an opaque ID, so nothing on disk says which studio it belongs to.
 * Whether one exists is read from disk.
 * A studio with no film in an available collection does not exist here.
 */
@Service
@RequiredArgsConstructor
public class StudioBannerService {

    private final StudioRepository studioRepository;
    private final MediaItemRepository mediaItemRepository;
    private final CollectionService collectionService;
    private final StudioBannerStorage storage;
    private final StudioBannerFolder folders;
    private final StudioBannerPictureRepository pictureRepository;

    /** A null position means the default framing. */
    public record Position(Integer x, Integer y, boolean excluded, boolean thumbnail) {
    }

    /** A banner to show in a small space. */
    public record Thumbnail(String url, Integer x, Integer y) {
    }

    /**
     * The studio's banner for a list, or null. Unlike the page it does not take
     * turns: a folder gives the picture chosen for this, or else its first one
     * that is not left out.
     * The caller has already checked that the studio may be seen.
     */
    @Transactional(readOnly = true)
    public Thumbnail thumbnail(Studio studio) {
        String base = "/api/v1/studios/" + studio.getId() + "/banner";
        List<Path> files = folders.list(studio.getBannerFolder());
        if (studio.getBannerThumbnailHash() != null) {
            for (Path file : files) {
                if (folders.hashOf(file).map(hash -> isThumbnail(studio, hash)).orElse(false)) {
                    var saved = pictureRepository.findByStudioIdAndContentHash(
                            studio.getId(), studio.getBannerThumbnailHash());
                    return new Thumbnail(base + "/pictures/" + pictureId(studio, file),
                            saved.map(StudioBannerPicture::getPositionX).orElse(null),
                            saved.map(StudioBannerPicture::getPositionY).orElse(null));
                }
            }
        }
        int broken = 0;
        for (Path file : files) {
            var hash = folders.hashOf(file);
            if (hash.isEmpty() || folders.read(file).isEmpty()) {
                if (++broken >= 5) {
                    break;
                }
                continue;
            }
            var saved = pictureRepository
                    .findByStudioIdAndContentHash(studio.getId(), hash.get())
                    .orElse(null);
            if (saved == null) {
                return new Thumbnail(base + "/pictures/" + pictureId(studio, file), null, null);
            }
            if (!Boolean.TRUE.equals(saved.getExcluded())) {
                return new Thumbnail(base + "/pictures/" + pictureId(studio, file),
                        saved.getPositionX(), saved.getPositionY());
            }
        }
        return storage.exists(owner(studio))
                ? new Thumbnail(base, studio.getBannerPositionX(), studio.getBannerPositionY())
                : null;
    }

    /** With a folder, picks a picture at random, other than the one shown last. */
    @Transactional(readOnly = true)
    public StudioDetailsDTO get(String studioId, String after) {
        return toDTO(requireVisible(studioId), after);
    }

    @Transactional
    public StudioDetailsDTO useFolder(String studioId, String folder) {
        Studio studio = requireVisible(studioId);
        Path path = requireFolder(folder);
        if (folders.list(path.toString()).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "That folder has no JPEG, PNG, WebP or GIF pictures up to 15 MB.");
        }
        studio.setBannerFolder(path.toString());
        return toDTO(studio, null);
    }

    /** Back to the single picture. Saved folder positions are kept. */
    @Transactional
    public StudioDetailsDTO stopUsingFolder(String studioId) {
        Studio studio = requireVisible(studioId);
        studio.setBannerFolder(null);
        return toDTO(studio, null);
    }

    @Transactional(readOnly = true)
    public List<String> pictureIds(String studioId) {
        Studio studio = requireVisible(studioId);
        return folders.list(studio.getBannerFolder()).stream()
                .map(file -> pictureId(studio, file))
                .toList();
    }

    @Transactional(readOnly = true)
    public StudioBannerFolder.Picture picture(String studioId, String pictureId) {
        return requirePicture(requireVisible(studioId), pictureId);
    }

    @Transactional(readOnly = true)
    public Position picturePosition(String studioId, String pictureId) {
        Studio studio = requireVisible(studioId);
        return positionOf(studio, requirePicture(studio, pictureId));
    }

    @Transactional
    public Position repositionPicture(
            String studioId, String pictureId, Integer positionX, Integer positionY) {
        Studio studio = requireVisible(studioId);
        requireValidPosition(positionX, positionY);
        if (positionX == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid banner position");
        }
        StudioBannerPicture saved = settingsFor(studio, requirePicture(studio, pictureId));
        saved.setPositionX(positionX);
        saved.setPositionY(positionY);
        pictureRepository.save(saved);
        return new Position(positionX, positionY, Boolean.TRUE.equals(saved.getExcluded()),
                isThumbnail(studio, saved.getContentHash()));
    }

    /** Leaves a picture out of the banner, or puts it back. The file stays. */
    @Transactional
    public Position excludePicture(String studioId, String pictureId, boolean excluded) {
        Studio studio = requireVisible(studioId);
        StudioBannerFolder.Picture picture = requirePicture(studio, pictureId);
        StudioBannerPicture saved = settingsFor(studio, picture);
        saved.setExcluded(excluded);
        pictureRepository.save(saved);
        return positionOf(studio, picture);
    }

    /**
     * Shows this folder picture in search, or goes back to the usual choice.
     * It may be one that is left out of the backdrops.
     */
    @Transactional
    public Position useAsThumbnail(String studioId, String pictureId, boolean chosen) {
        Studio studio = requireVisible(studioId);
        StudioBannerFolder.Picture picture = requirePicture(studio, pictureId);
        if (chosen) {
            studio.setBannerThumbnailHash(picture.hash());
        } else if (isThumbnail(studio, picture.hash())) {
            studio.setBannerThumbnailHash(null);
        }
        return positionOf(studio, picture);
    }

    private static boolean isThumbnail(Studio studio, String hash) {
        return hash.equals(studio.getBannerThumbnailHash());
    }

    private StudioBannerPicture settingsFor(Studio studio, StudioBannerFolder.Picture picture) {
        return pictureRepository
                .findByStudioIdAndContentHash(studio.getId(), picture.hash())
                .orElseGet(() -> {
                    StudioBannerPicture created = new StudioBannerPicture();
                    created.setStudioId(studio.getId());
                    created.setContentHash(picture.hash());
                    created.setPositionX(50);
                    created.setPositionY(45);
                    return created;
                });
    }

    /** A new picture starts at the given position, or at the default framing. */
    @Transactional
    public StudioDetailsDTO upload(
            String studioId, MultipartFile file, Integer positionX, Integer positionY) {
        Studio studio = requireVisible(studioId);
        requireValidPosition(positionX, positionY);
        storage.store(owner(studio), file);
        place(studio, positionX, positionY);
        // A newly uploaded picture is the one to show.
        studio.setBannerFolder(null);
        return toDTO(studio, null);
    }

    /** Moves the current banner. The stored picture is not touched. */
    @Transactional
    public StudioDetailsDTO reposition(String studioId, Integer positionX, Integer positionY) {
        Studio studio = requireVisible(studioId);
        requireValidPosition(positionX, positionY);
        if (!storage.exists(owner(studio))) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Banner not found");
        }
        place(studio, positionX, positionY);
        return toDTO(studio, null);
    }

    @Transactional
    public StudioDetailsDTO remove(String studioId) {
        Studio studio = requireVisible(studioId);
        storage.remove(owner(studio));
        place(studio, null, null);
        return toDTO(studio, null);
    }

    @Transactional(readOnly = true)
    public ProfileImageCipher.Decrypted read(String studioId) {
        return storage.read(owner(requireVisible(studioId)));
    }

    private Studio requireVisible(String studioId) {
        List<String> collectionIds = collectionService.getAvailableCollectionIds();
        boolean visible = !collectionIds.isEmpty()
                && mediaItemRepository
                .findVideosByStudio(studioId, collectionIds, PageRequest.of(0, 1))
                .getTotalElements() > 0;
        return (visible ? studioRepository.findById(studioId) : java.util.Optional.<Studio>empty())
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Studio not found"));
    }

    private void place(Studio studio, Integer positionX, Integer positionY) {
        studio.setBannerPositionX(positionX);
        studio.setBannerPositionY(positionY);
    }

    /** Both values or neither, each between 0 and 100. */
    private static void requireValidPosition(Integer x, Integer y) {
        boolean unset = x == null && y == null;
        boolean inRange = x != null && y != null
                && x >= 0 && x <= 100 && y >= 0 && y <= 100;
        if (!unset && !inRange) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Invalid banner position");
        }
    }

    /**
     * The folder name for a studio: always the same for that studio, and
     * shaped like the random IDs that actor folders have.
     */
    static String owner(Studio studio) {
        byte[] seed = ("studio:" + studio.getId()).getBytes(StandardCharsets.UTF_8);
        StringBuilder id = new StringBuilder(UUID.nameUUIDFromBytes(seed).toString());
        id.setCharAt(14, '4');
        return id.toString();
    }

    private StudioDetailsDTO toDTO(Studio studio, String after) {
        String base = "/api/v1/studios/" + studio.getId() + "/banner";
        boolean uploaded = storage.exists(owner(studio));
        String imageUrl = uploaded ? base : null;
        Integer imageX = uploaded ? studio.getBannerPositionX() : null;
        Integer imageY = uploaded ? studio.getBannerPositionY() : null;
        boolean folderChosen = studio.getBannerFolder() != null;

        // A folder that is away or empty quietly leaves the single picture in place.
        List<Path> files = new ArrayList<>(folders.list(studio.getBannerFolder()));
        Collections.shuffle(files);
        if (files.size() > 1) {
            files.sort((a, b) -> Boolean.compare(
                    pictureId(studio, a).equals(after), pictureId(studio, b).equals(after)));
        }
        // A few broken files are passed over; left-out pictures do not count.
        int broken = 0;
        for (Path file : files) {
            if (broken >= 5) {
                break;
            }
            var hash = folders.hashOf(file);
            if (hash.isEmpty()) {
                broken++;
                continue;
            }
            if (pictureRepository.findByStudioIdAndContentHash(studio.getId(), hash.get())
                    .map(saved -> Boolean.TRUE.equals(saved.getExcluded()))
                    .orElse(false)) {
                continue;
            }
            var picture = folders.read(file);
            if (picture.isPresent()) {
                String id = pictureId(studio, file);
                Position position = positionOf(studio, picture.get());
                return new StudioDetailsDTO(studio.getId(), studio.getName(),
                        base + "/pictures/" + id, position.x(), position.y(), id,
                        folderChosen, imageUrl, imageX, imageY);
            }
        }
        return new StudioDetailsDTO(studio.getId(), studio.getName(),
                imageUrl, imageX, imageY, null, folderChosen, imageUrl, imageX, imageY);
    }

    private Position positionOf(Studio studio, StudioBannerFolder.Picture picture) {
        return pictureRepository
                .findByStudioIdAndContentHash(studio.getId(), picture.hash())
                .map(saved -> new Position(saved.getPositionX(), saved.getPositionY(),
                        Boolean.TRUE.equals(saved.getExcluded()),
                        isThumbnail(studio, picture.hash())))
                .orElse(new Position(null, null, false, isThumbnail(studio, picture.hash())));
    }

    /** An ID that says nothing about the file's name. */
    private static String pictureId(Studio studio, Path file) {
        byte[] seed = (studio.getId() + "/" + file.getFileName()).getBytes(StandardCharsets.UTF_8);
        return UUID.nameUUIDFromBytes(seed).toString();
    }

    /** The requested ID only ever picks from the folder's own list. */
    private StudioBannerFolder.Picture requirePicture(Studio studio, String pictureId) {
        return folders.list(studio.getBannerFolder()).stream()
                .filter(file -> pictureId(studio, file).equals(pictureId))
                .findFirst()
                .flatMap(folders::read)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Picture not found"));
    }

    private static Path requireFolder(String folder) {
        try {
            if (folder != null && !folder.isBlank()) {
                Path path = Path.of(folder.trim());
                if (path.isAbsolute() && Files.isDirectory(path)) {
                    return path.normalize();
                }
            }
        } catch (InvalidPathException ex) {
            // Answered like a folder that does not exist.
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "That folder cannot be opened");
    }
}
