package com.webvideoplayer.player.repositories;

import com.webvideoplayer.player.entities.StudioBannerPicture;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;

public interface StudioBannerPictureRepository extends JpaRepository<StudioBannerPicture, String> {
    List<StudioBannerPicture> findByStudioId(String studioId);

    Optional<StudioBannerPicture> findByStudioIdAndContentHash(String studioId, String contentHash);
}
