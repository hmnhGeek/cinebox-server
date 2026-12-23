package com.webvideoplayer.player.auth;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.UuidGenerator;

/** A member may see this collection. Administrators see everything and have no rows. */
@Getter
@NoArgsConstructor
@Entity
@Table(name = "user_collection_access",
        uniqueConstraints = @UniqueConstraint(name = "uk_user_collection_access",
                columnNames = {"user_id", "kind", "collection_id"}))
public class CollectionGrant {

    public static final String MOVIE = "MOVIE";
    public static final String PHOTO = "PHOTO";

    @Id
    @GeneratedValue
    @UuidGenerator
    @Column(nullable = false, updatable = false, length = 36)
    private String id;

    @Column(name = "user_id", nullable = false, length = 64)
    private String userId;

    @Column(name = "collection_id", nullable = false, length = 36)
    private String collectionId;

    @Column(nullable = false, length = 16)
    private String kind;

    public CollectionGrant(String userId, String kind, String collectionId) {
        this.userId = userId;
        this.kind = kind;
        this.collectionId = collectionId;
    }
}
