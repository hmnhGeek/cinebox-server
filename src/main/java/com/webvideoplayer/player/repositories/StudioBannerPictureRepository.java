package com.webvideoplayer.player.repositories;

import com.webvideoplayer.player.entities.StudioBannerPicture;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;

public interface StudioBannerPictureRepository extends JpaRepository<StudioBannerPicture, String> {
    Optional<StudioBannerPicture> findByStudioIdAndContentHash(String studioId, String contentHash);
}
