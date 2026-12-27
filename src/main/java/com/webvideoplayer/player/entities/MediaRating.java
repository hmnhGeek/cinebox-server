package com.webvideoplayer.player.entities;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.UuidGenerator;

/** One person's rating of one film, in half stars: 1 is half a star, 10 is five. */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(
        name = "media_ratings",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_media_ratings_owner_media_item",
                columnNames = {"owner_id", "media_item_id"}
        )
)
public class MediaRating {

    @Id
    @GeneratedValue
    @UuidGenerator
    @Column(nullable = false, updatable = false, length = 36)
    private String id;

    @Column(name = "owner_id", nullable = false, length = 64)
    private String ownerId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "media_item_id", nullable = false)
    private MediaItem mediaItem;

    @Column(name = "half_stars", nullable = false)
    private int halfStars;
}
