package com.webvideoplayer.player.repositories;

import com.webvideoplayer.player.entities.PersonAlias;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface PersonAliasRepository extends JpaRepository<PersonAlias, String> {

    Optional<PersonAlias> findByAliasNormalized(String aliasNormalized);

    List<PersonAlias> findByPersonId(String personId);
}
