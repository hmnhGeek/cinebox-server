package com.webvideoplayer.player.entities;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.UuidGenerator;

import java.time.Instant;

/**
 * Another name for an actor, left behind when two actors were merged. A name found in a
 * film's metadata or on an album that matches an alias belongs to the actor it points at,
 * so a merge is not undone by the next scan. It is also the record of what was merged.
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(
        name = "person_aliases",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_person_alias_normalized",
                columnNames = "alias_normalized"
        ),
        indexes = @Index(name = "idx_person_alias_person", columnList = "person_id")
)
public class PersonAlias {

    @Id
    @GeneratedValue
    @UuidGenerator
    private String id;

    /** The name as it was written. */
    @Column(name = "alias_name", nullable = false)
    private String aliasName;

    /** Lower-case form, matched the same way as {@code people.normalized_name}. */
    @Column(name = "alias_normalized", nullable = false)
    private String aliasNormalized;

    /** The actor this name now belongs to. */
    @Column(name = "person_id", nullable = false)
    private String personId;

    @Column(name = "merged_at", nullable = false)
    private Instant mergedAt = Instant.now();
}
