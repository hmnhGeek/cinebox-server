package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.entities.MediaItemPerson;
import com.webvideoplayer.player.entities.Person;
import com.webvideoplayer.player.entities.PersonAlias;
import com.webvideoplayer.player.entities.PersonProfile;
import com.webvideoplayer.player.entities.PhotoLabel;
import com.webvideoplayer.player.repositories.MediaItemPersonRepository;
import com.webvideoplayer.player.repositories.PersonAliasRepository;
import com.webvideoplayer.player.repositories.PersonProfileRepository;
import com.webvideoplayer.player.repositories.PersonRepository;
import com.webvideoplayer.player.repositories.PhotoLabelRepository;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Merges actors that are the same person under different names. Everything of the duplicates
 * moves to the actor that is kept, and each old name is remembered as an alias so that the next
 * scan of the library or an album does not bring the duplicate back. Media files, NFO files and
 * photo folders are never touched.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PersonMergeService {

    static final int MAX_DUPLICATES = 20;
    private static final String PERSON_KIND = "PERSON";
    private static final String[] SLOTS = {"profile", "hero"};

    private final PersonRepository people;
    private final PersonAliasRepository aliases;
    private final MediaItemPersonRepository links;
    private final PhotoLabelRepository labels;
    private final PersonProfileRepository profiles;
    private final PersonProfileStorageService storage;
    private final EntityManager entityManager;

    /** What a merge would move, so it can be shown before anything changes. */
    public record Preview(String id, String name, long movies, long albums,
                          boolean hasPortrait, boolean hasBiography) {
    }

    public record Result(String personId, String name, int movieLinks, int albumLabels,
                         List<String> aliases) {
    }

    @Transactional(readOnly = true)
    public List<Preview> preview(List<String> ids) {
        Set<String> wanted = distinct(ids);
        if (wanted.size() > MAX_DUPLICATES + 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Too many actors at once");
        }
        List<Preview> out = new ArrayList<>();
        for (String id : wanted) {
            Person person = find(id);
            PersonProfile profile = profiles.findById(id).orElse(null);
            out.add(new Preview(
                    person.getId(),
                    person.getName(),
                    links.countByPerson_Id(id),
                    labels.findForPerson(id, person.getNormalizedName()).size(),
                    profile != null && hasText(profile.getProfileImagePath()),
                    profile != null && hasText(profile.getBiography())));
        }
        return out;
    }

    /**
     * @param survivorId   the actor that stays
     * @param duplicateIds the actors that are folded into it
     * @param displayName  the name the actor ends up with; empty keeps the survivor's own
     */
    @Transactional
    public Result merge(String survivorId, List<String> duplicateIds, String displayName) {
        Person survivor = find(survivorId);

        Set<String> ids = distinct(duplicateIds);
        if (ids.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose the actors to merge");
        }
        if (ids.size() > MAX_DUPLICATES) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Too many actors at once");
        }
        if (ids.contains(survivorId)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "An actor cannot be merged into itself");
        }
        List<Person> duplicates = new ArrayList<>();
        for (String id : ids) {
            duplicates.add(find(id));
        }

        String oldName = survivor.getName();
        String oldKey = survivor.getNormalizedName();
        String newName = tidy(displayName).isEmpty() ? oldName : tidy(displayName);
        String newKey = newName.toLowerCase(Locale.ROOT);
        checkNameFree(survivor, duplicates, newKey);

        int movieLinks = 0;
        int albumLabels = 0;

        // Films: the survivor takes the roles; a role both already have is kept once.
        Map<String, MediaItemPerson> roles = new HashMap<>();
        for (MediaItemPerson link : links.findByPerson_Id(survivorId)) {
            roles.put(roleKey(link), link);
        }
        for (Person duplicate : duplicates) {
            for (MediaItemPerson link : links.findByPerson_Id(duplicate.getId())) {
                MediaItemPerson same = roles.get(roleKey(link));
                if (same == null) {
                    link.setPerson(survivor);
                    roles.put(roleKey(link), link);
                } else {
                    if (!hasText(same.getCharacterName()) && hasText(link.getCharacterName())) {
                        same.setCharacterName(link.getCharacterName());
                    }
                    links.delete(link);
                }
                movieLinks++;
            }
        }

        // Albums: every label that named a duplicate now names the survivor.
        if (!newKey.equals(oldKey)) {
            albumLabels += moveLabels(labels.findForPerson(survivorId, oldKey), survivor, newName, newKey);
        }
        for (Person duplicate : duplicates) {
            albumLabels += moveLabels(
                    labels.findForPerson(duplicate.getId(), duplicate.getNormalizedName()),
                    survivor, newName, newKey);
        }

        // Profiles: what the survivor lacks is copied over; nothing it has is overwritten.
        List<String> filesToRemove = new ArrayList<>();
        for (Person duplicate : duplicates) {
            if (foldProfile(survivor, duplicate)) {
                filesToRemove.add(duplicate.getId());
            }
        }

        // Aliases already pointing at a duplicate follow it to the survivor.
        for (Person duplicate : duplicates) {
            for (PersonAlias alias : aliases.findByPersonId(duplicate.getId())) {
                alias.setPersonId(survivorId);
            }
        }

        people.deleteAll(duplicates);
        // The names must be free before the survivor can take one of them.
        entityManager.flush();

        survivor.setName(newName);
        survivor.setNormalizedName(newKey);

        List<String> remembered = new ArrayList<>();
        if (!newKey.equals(oldKey)) {
            remember(oldName, oldKey, survivorId, remembered);
        }
        for (Person duplicate : duplicates) {
            remember(duplicate.getName(), duplicate.getNormalizedName(), survivorId, remembered);
        }
        // The kept name is the actor's own, not an alias of it.
        aliases.findByAliasNormalized(newKey).ifPresent(aliases::delete);

        removeFilesAfterCommit(filesToRemove);
        log.info("Merged {} actor(s): {} film link(s), {} album label(s)",
                duplicates.size(), movieLinks, albumLabels);
        return new Result(survivorId, newName, movieLinks, albumLabels, remembered);
    }

    private Person find(String id) {
        return people.findById(id).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "Actor not found"));
    }

    private void checkNameFree(Person survivor, List<Person> duplicates, String newKey) {
        if (newKey.isEmpty() || newKey.length() > 200) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a valid name");
        }
        if (newKey.equals(survivor.getNormalizedName())
                || duplicates.stream().anyMatch(d -> d.getNormalizedName().equals(newKey))) {
            return;
        }
        boolean takenByActor = people.findByNormalizedName(newKey).isPresent();
        boolean takenByOtherAlias = aliases.findByAliasNormalized(newKey)
                .map(a -> !a.getPersonId().equals(survivor.getId())
                        && duplicates.stream().noneMatch(d -> d.getId().equals(a.getPersonId())))
                .orElse(false);
        if (takenByActor || takenByOtherAlias) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Another actor already has that name");
        }
    }

    /** Points labels at the survivor under its name; on an album that has it already, keeps one. */
    private int moveLabels(List<PhotoLabel> found, Person survivor, String name, String key) {
        int moved = 0;
        for (PhotoLabel label : new ArrayList<>(found)) {
            PhotoLabel same = labels.findByCollectionIdAndAlbumPath(label.getCollectionId(), label.getAlbumPath())
                    .stream()
                    .filter(l -> l != label && PERSON_KIND.equals(l.getKind()) && key.equals(l.getLabelKey()))
                    .findFirst().orElse(null);
            if (same != null) {
                // Someone removed from an album stays removed only if both said so.
                same.setRemoved(same.isRemoved() && label.isRemoved());
                same.setPersonId(survivor.getId());
                labels.delete(label);
            } else {
                label.setLabel(name);
                label.setLabelKey(key);
                label.setPersonId(survivor.getId());
            }
            moved++;
        }
        return moved;
    }

    /** Copies a duplicate's biography and pictures to the survivor where it has none. */
    private boolean foldProfile(Person survivor, Person duplicate) {
        PersonProfile source = profiles.findById(duplicate.getId()).orElse(null);
        if (source == null) {
            return false;
        }
        PersonProfile target = profiles.findById(survivor.getId()).orElse(null);
        if (target == null) {
            target = new PersonProfile();
            target.setPerson(survivor);
            entityManager.persist(target);
        }
        if (!hasText(target.getBiography()) && hasText(source.getBiography())) {
            target.setBiography(source.getBiography());
        }
        boolean hadFiles = false;
        for (String slot : SLOTS) {
            boolean hero = "hero".equals(slot);
            String from = hero ? source.getHeroImagePath() : source.getProfileImagePath();
            String have = hero ? target.getHeroImagePath() : target.getProfileImagePath();
            if (!hasText(from)) {
                continue;
            }
            hadFiles = true;
            if (hasText(have)) {
                continue;
            }
            try {
                ProfileImageCipher.Decrypted image = storage.read(from);
                String stored = storage.store(survivor.getId(), slot,
                        new AlbumImage(image.bytes(), image.contentType()));
                if (hero) {
                    target.setHeroImagePath(stored);
                } else {
                    target.setProfileImagePath(stored);
                }
            } catch (ResponseStatusException ex) {
                // A picture that is already gone is not worth stopping the merge for.
                if (ex.getStatusCode() != HttpStatus.NOT_FOUND) {
                    throw ex;
                }
            }
        }
        profiles.delete(source);
        return hadFiles;
    }

    private void remember(String name, String key, String personId, List<String> remembered) {
        PersonAlias alias = aliases.findByAliasNormalized(key).orElseGet(PersonAlias::new);
        alias.setAliasName(name);
        alias.setAliasNormalized(key);
        alias.setPersonId(personId);
        aliases.save(alias);
        remembered.add(name);
    }

    /** The old pictures go only once the merge is safely stored. */
    private void removeFilesAfterCommit(List<String> personIds) {
        if (personIds.isEmpty() || !TransactionSynchronizationManager.isSynchronizationActive()) {
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                for (String id : personIds) {
                    try {
                        storage.remove(id);
                    } catch (RuntimeException ex) {
                        log.warn("Pictures of a merged actor could not be removed");
                    }
                }
            }
        });
    }

    private static String roleKey(MediaItemPerson link) {
        return link.getMediaItem().getId() + "|" + link.getRole();
    }

    private static Set<String> distinct(List<String> ids) {
        Set<String> out = new LinkedHashSet<>();
        if (ids != null) {
            ids.stream().filter(PersonMergeService::hasText).map(String::trim).forEach(out::add);
        }
        return out;
    }

    private static String tidy(String value) {
        return value == null ? "" : value.replaceAll("[\\p{Cntrl}\\s]+", " ").trim();
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
