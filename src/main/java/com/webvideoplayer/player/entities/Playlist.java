package com.webvideoplayer.player.entities;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.UuidGenerator;

import java.time.Instant;

/** A named list of films and videos belonging to one account. */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "playlists", indexes = @Index(name = "idx_playlists_owner", columnList = "owner_id"))
public class Playlist {

    @Id
    @GeneratedValue
    @UuidGenerator
    @Column(nullable = false, updatable = false, length = 36)
    private String id;

    @Column(name = "owner_id", nullable = false, length = 64)
    private String ownerId;

    @Column(nullable = false, length = 80)
    private String name;

    /** Optional; null when the owner has not written one. */
    @Column(length = 500)
    private String description;

    /** A longer tale about the playlist, read in the story reader; null when there is none. */
    @Column(length = 5000)
    private String story;

    /** The story's own name, apart from the playlist's; null when there is no story. */
    @Column(name = "story_title", length = 100)
    private String storyTitle;

    /** A line shown under the story's title; null when it has none. */
    @Column(name = "story_tagline", length = 300)
    private String storyTagline;

    /** The music the story is read with; null when there is no story. */
    @Column(name = "story_mood", length = 16)
    private String storyMood;

    /** When the owner starred it; null when it is not starred. */
    @Column(name = "starred_at")
    private Instant starredAt;

    /** The pictures chosen for the card, in order, one "titleId:galleryImageId" to a line. */
    @Column(name = "cover_picks", length = 2000)
    private String coverPicks;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @PrePersist
    protected void onCreate() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
    }
}
