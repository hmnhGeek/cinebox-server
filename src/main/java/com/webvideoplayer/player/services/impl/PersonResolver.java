package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.entities.Person;
import com.webvideoplayer.player.repositories.PersonAliasRepository;
import com.webvideoplayer.player.repositories.PersonRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Finds the actor a name belongs to: through the aliases left by a merge first, then by the
 * actor's own name. Every place that turns a name into an actor goes through here.
 */
@Service
@RequiredArgsConstructor
public class PersonResolver {

    private final PersonRepository people;
    private final PersonAliasRepository aliases;

    /** Every merged-away name and the actor id it now belongs to. */
    public Map<String, String> aliasTargets() {
        Map<String, String> out = new HashMap<>();
        aliases.findAll().forEach(a -> out.put(a.getAliasNormalized(), a.getPersonId()));
        return out;
    }

    public Optional<Person> find(String normalizedName) {
        return aliases.findByAliasNormalized(normalizedName)
                .flatMap(alias -> people.findById(alias.getPersonId()))
                .or(() -> people.findByNormalizedName(normalizedName));
    }
}
