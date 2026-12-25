package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.dto.StudioDetailsDTO;
import com.webvideoplayer.player.entities.Studio;
import com.webvideoplayer.player.repositories.MediaItemRepository;
import com.webvideoplayer.player.repositories.StudioRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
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

    @Transactional(readOnly = true)
    public StudioDetailsDTO get(String studioId) {
        return toDTO(requireVisible(studioId));
    }

    /** A new picture starts at the given position, or at the default framing. */
    @Transactional
    public StudioDetailsDTO upload(
            String studioId, MultipartFile file, Integer positionX, Integer positionY) {
        Studio studio = requireVisible(studioId);
        requireValidPosition(positionX, positionY);
        storage.store(owner(studio), file);
        place(studio, positionX, positionY);
        return toDTO(studio);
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
        return toDTO(studio);
    }

    @Transactional
    public StudioDetailsDTO remove(String studioId) {
        Studio studio = requireVisible(studioId);
        storage.remove(owner(studio));
        place(studio, null, null);
        return toDTO(studio);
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

    private StudioDetailsDTO toDTO(Studio studio) {
        boolean hasBanner = storage.exists(owner(studio));
        return new StudioDetailsDTO(
                studio.getId(),
                studio.getName(),
                hasBanner ? "/api/v1/studios/" + studio.getId() + "/banner" : null,
                hasBanner ? studio.getBannerPositionX() : null,
                hasBanner ? studio.getBannerPositionY() : null);
    }
}
