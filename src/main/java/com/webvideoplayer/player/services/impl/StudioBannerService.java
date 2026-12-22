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
 * The user's own banner picture for a studio. It is stored exactly like an
 * actor's backdrop: the same encryption and checks, as hero.cbx in a folder
 * named by an opaque ID, so nothing on disk says it belongs to a studio.
 * Whether one exists is read from disk.
 * A studio with no film in an available collection does not exist here.
 */
@Service
@RequiredArgsConstructor
public class StudioBannerService {

    private static final String SLOT = "hero";

    private final StudioRepository studioRepository;
    private final MediaItemRepository mediaItemRepository;
    private final CollectionService collectionService;
    private final PersonProfileStorageService storageService;

    @Transactional(readOnly = true)
    public StudioDetailsDTO get(String studioId) {
        return toDTO(requireVisible(studioId));
    }

    @Transactional(readOnly = true)
    public StudioDetailsDTO upload(String studioId, MultipartFile file) {
        Studio studio = requireVisible(studioId);
        storageService.store(owner(studio), SLOT, file);
        return toDTO(studio);
    }

    @Transactional(readOnly = true)
    public StudioDetailsDTO remove(String studioId) {
        Studio studio = requireVisible(studioId);
        storageService.remove(owner(studio));
        return toDTO(studio);
    }

    @Transactional(readOnly = true)
    public ProfileImageCipher.Decrypted read(String studioId) {
        return storageService.read(storedPath(requireVisible(studioId)));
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

    private static String storedPath(Studio studio) {
        return owner(studio) + "/" + SLOT + "." + ProfileImageCipher.EXTENSION;
    }

    private StudioDetailsDTO toDTO(Studio studio) {
        return new StudioDetailsDTO(
                studio.getId(),
                studio.getName(),
                storageService.exists(storedPath(studio))
                        ? "/api/v1/studios/" + studio.getId() + "/banner"
                        : null);
    }
}
