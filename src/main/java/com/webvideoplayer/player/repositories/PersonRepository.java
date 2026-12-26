
package com.webvideoplayer.player.repositories;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.util.Collection;
import java.util.List;
import com.webvideoplayer.player.entities.Person;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;

public interface PersonRepository extends JpaRepository<Person, String> {
    Optional<Person> findByNormalizedName(String normalizedName);

    /** Actors with a film in these movie collections and a backdrop on their profile. */
    @Query("""
            SELECT p FROM Person p
            WHERE EXISTS (SELECT mip.person.id FROM MediaItemPerson mip
                          WHERE mip.person = p AND UPPER(mip.role) = 'ACTOR'
                            AND mip.mediaItem.collection.id IN :collectionIds)
              AND EXISTS (SELECT pp.personId FROM PersonProfile pp
                          WHERE pp.personId = p.id AND pp.heroImagePath IS NOT NULL
                            AND TRIM(pp.heroImagePath) <> '')
            """)
    List<Person> findActorsWithBackdrop(@Param("collectionIds") Collection<String> collectionIds);

    /**
     * Actors with a film in these movie collections, or named on a photo album
     * ({@code photoIds}). Pass a placeholder rather than an empty list.
     */
    @Query("""
            SELECT p FROM Person p
            WHERE (:query = '' OR LOWER(COALESCE(p.name, '')) LIKE LOWER(CONCAT('%', :query, '%'))
                   OR EXISTS (SELECT al.id FROM PersonAlias al
                              WHERE al.personId = p.id
                                AND LOWER(al.aliasName) LIKE LOWER(CONCAT('%', :query, '%'))))
              AND (p.id IN :photoIds
                   OR EXISTS (SELECT mip.person.id FROM MediaItemPerson mip
                              WHERE mip.person = p AND UPPER(mip.role) = 'ACTOR'
                                AND mip.mediaItem.collection.id IN :collectionIds))
              AND (:portraitOnly = false
                   OR EXISTS (SELECT pp.personId FROM PersonProfile pp
                              WHERE pp.personId = p.id AND pp.profileImagePath IS NOT NULL
                                AND TRIM(pp.profileImagePath) <> ''))
            ORDER BY LOWER(COALESCE(p.name, '')) ASC, p.id ASC
            """)
    Page<Person> findActors(@Param("query") String query,
                            @Param("collectionIds") Collection<String> collectionIds,
                            @Param("photoIds") Collection<String> photoIds,
                            @Param("portraitOnly") boolean portraitOnly,
                            Pageable pageable);
}
