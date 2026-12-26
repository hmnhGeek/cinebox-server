package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.dto.StudioDetailsDTO;
import com.webvideoplayer.player.dto.StudioImportDTO;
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
    private final StudioBannerImports imports;

    /** A null position means the default framing. */
    public record Position(Integer x, Integer y, boolean excluded) {
    }

    /** The picture uploaded for search results, or null. It is not one of the banners. */
    public String thumbnailUrl(Studio studio) {
        return storage.exists(thumbnailOwner(studio))
                ? "/api/v1/studios/" + studio.getId() + "/thumbnail"
                : null;
    }

    @Transactional
    public StudioDetailsDTO uploadThumbnail(String studioId, MultipartFile file) {
        Studio studio = requireVisible(studioId);
        storage.store(thumbnailOwner(studio), file);
        return toDTO(studio, null);
    }

    @Transactional
    public StudioDetailsDTO removeThumbnail(String studioId) {
        Studio studio = requireVisible(studioId);
        storage.remove(thumbnailOwner(studio));
        return toDTO(studio, null);
    }

    @Transactional(readOnly = true)
    public ProfileImageCipher.Decrypted readThumbnail(String studioId) {
        return storage.read(thumbnailOwner(requireVisible(studioId)));
    }

    /** For a studio already known to be visible to the viewer. */
    StudioDetailsDTO present(Studio studio) {
        return toDTO(studio, null);
    }

    /** Whether there is a picture to show, without choosing one. */
    boolean hasBanner(Studio studio) {
        return storage.exists(owner(studio))
                || Boolean.TRUE.equals(studio.getBannerRotation())
                && imported(studio).stream()
                .anyMatch(saved -> !Boolean.TRUE.equals(saved.getExcluded()));
    }

    /** With a folder, picks a picture at random, other than the one shown last. */
    @Transactional(readOnly = true)
    public StudioDetailsDTO get(String studioId, String after) {
        return toDTO(requireVisible(studioId), after);
    }

    /**
     * Starts saving an encrypted copy of every picture in the folder, to take
     * turns. The folder is only read, and pictures imported before are kept.
     */
    @Transactional(readOnly = true)
    public StudioImportDTO importFolder(String studioId, String folder) {
        Studio studio = requireVisible(studioId);
        return imports.start(studio, requireFolder(folder));
    }

    /** Lets the imported pictures take turns again. */
    @Transactional
    public StudioDetailsDTO useImported(String studioId) {
        Studio studio = requireVisible(studioId);
        studio.setBannerRotation(true);
        return toDTO(studio, null);
    }

    /** Deletes CineBox's copies. Their settings are kept for a later import. */
    @Transactional
    public StudioDetailsDTO removePictures(String studioId) {
        Studio studio = requireVisible(studioId);
        if (imports.isActive(studioId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Wait for the import to finish, or stop it, before removing.");
        }
        imported(studio).forEach(saved -> storage.remove(pictureId(studio, saved.getContentHash())));
        studio.setBannerRotation(false);
        return toDTO(studio, null);
    }

    /** Back to the single picture. The imported ones stay. */
    @Transactional
    public StudioDetailsDTO stopUsingFolder(String studioId) {
        Studio studio = requireVisible(studioId);
        studio.setBannerRotation(false);
        return toDTO(studio, null);
    }

    @Transactional(readOnly = true)
    public List<String> pictureIds(String studioId) {
        Studio studio = requireVisible(studioId);
        return imported(studio).stream()
                .map(saved -> pictureId(studio, saved.getContentHash()))
                .sorted()
                .toList();
    }

    @Transactional(readOnly = true)
    public ProfileImageCipher.Decrypted picture(String studioId, String pictureId) {
        requirePicture(requireVisible(studioId), pictureId);
        return storage.read(pictureId);
    }

    @Transactional(readOnly = true)
    public Position picturePosition(String studioId, String pictureId) {
        Studio studio = requireVisible(studioId);
        return positionOf(requirePicture(studio, pictureId));
    }

    @Transactional
    public Position repositionPicture(
            String studioId, String pictureId, Integer positionX, Integer positionY) {
        Studio studio = requireVisible(studioId);
        requireValidPosition(positionX, positionY);
        if (positionX == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid banner position");
        }
        StudioBannerPicture saved = requirePicture(studio, pictureId);
        saved.setPositionX(positionX);
        saved.setPositionY(positionY);
        pictureRepository.save(saved);
        return new Position(positionX, positionY, Boolean.TRUE.equals(saved.getExcluded()));
    }

    /** Leaves a picture out of the banner, or puts it back. The file stays. */
    @Transactional
    public Position excludePicture(String studioId, String pictureId, boolean excluded) {
        Studio studio = requireVisible(studioId);
        StudioBannerPicture saved = requirePicture(studio, pictureId);
        saved.setExcluded(excluded);
        pictureRepository.save(saved);
        return positionOf(saved);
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
        studio.setBannerRotation(false);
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
        return opaqueId("studio:" + studio.getId());
    }

    private static String thumbnailOwner(Studio studio) {
        return opaqueId("studio-thumbnail:" + studio.getId());
    }

    private static String opaqueId(String name) {
        byte[] seed = name.getBytes(StandardCharsets.UTF_8);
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
        List<StudioBannerPicture> pictures = new ArrayList<>(imported(studio));
        boolean hasPictures = !pictures.isEmpty();
        boolean folderChosen = hasPictures && Boolean.TRUE.equals(studio.getBannerRotation());

        if (folderChosen) {
            pictures.removeIf(saved -> Boolean.TRUE.equals(saved.getExcluded()));
            Collections.shuffle(pictures);
            if (pictures.size() > 1) {
                pictures.sort((a, b) -> Boolean.compare(
                        pictureId(studio, a.getContentHash()).equals(after),
                        pictureId(studio, b.getContentHash()).equals(after)));
            }
            if (!pictures.isEmpty()) {
                StudioBannerPicture picked = pictures.get(0);
                String id = pictureId(studio, picked.getContentHash());
                Position position = positionOf(picked);
                return new StudioDetailsDTO(studio.getId(), studio.getName(),
                        base + "/pictures/" + id, position.x(), position.y(), id,
                        true, imageUrl, imageX, imageY, thumbnailUrl(studio), true);
            }
        }
        return new StudioDetailsDTO(studio.getId(), studio.getName(),
                imageUrl, imageX, imageY, null, folderChosen, imageUrl, imageX, imageY,
                thumbnailUrl(studio), hasPictures);
    }

    /** The pictures that have a stored copy; other rows only remember settings. */
    private List<StudioBannerPicture> imported(Studio studio) {
        return pictureRepository.findByStudioId(studio.getId()).stream()
                .filter(saved -> storage.exists(pictureId(studio, saved.getContentHash())))
                .toList();
    }

    private static Position positionOf(StudioBannerPicture saved) {
        return new Position(saved.getPositionX(), saved.getPositionY(),
                Boolean.TRUE.equals(saved.getExcluded()));
    }

    /** Also the copy's folder name: it says nothing about the file it came from. */
    static String pictureId(Studio studio, String hash) {
        return opaqueId("studio-picture:" + studio.getId() + ":" + hash);
    }

    /** The requested ID only ever picks from the studio's own pictures. */
    private StudioBannerPicture requirePicture(Studio studio, String pictureId) {
        return imported(studio).stream()
                .filter(saved -> pictureId(studio, saved.getContentHash()).equals(pictureId))
                .findFirst()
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
