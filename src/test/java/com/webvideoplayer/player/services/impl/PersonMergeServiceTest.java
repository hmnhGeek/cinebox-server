package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.entities.MediaItem;
import com.webvideoplayer.player.entities.MediaItemPerson;
import com.webvideoplayer.player.entities.Person;
import com.webvideoplayer.player.entities.PersonAlias;
import com.webvideoplayer.player.entities.PhotoLabel;
import com.webvideoplayer.player.repositories.MediaItemPersonRepository;
import com.webvideoplayer.player.repositories.PersonAliasRepository;
import com.webvideoplayer.player.repositories.PersonProfileRepository;
import com.webvideoplayer.player.repositories.PersonRepository;
import com.webvideoplayer.player.repositories.PhotoLabelRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PersonMergeServiceTest {

    PersonRepository people = mock(PersonRepository.class);
    PersonAliasRepository aliases = mock(PersonAliasRepository.class);
    MediaItemPersonRepository links = mock(MediaItemPersonRepository.class);
    PhotoLabelRepository labels = mock(PhotoLabelRepository.class);
    PersonProfileRepository profiles = mock(PersonProfileRepository.class);
    PersonMergeService service;

    Person keep = person("p1", "Asha Rao");
    Person dup = person("p2", "A. Rao");

    final List<PersonAlias> saved = new ArrayList<>();

    @BeforeEach
    void setUp() {
        service = new PersonMergeService(people, aliases, links, labels, profiles,
                mock(PersonProfileStorageService.class), mock(EntityManager.class));
        when(people.findById("p1")).thenReturn(Optional.of(keep));
        when(people.findById("p2")).thenReturn(Optional.of(dup));
        when(aliases.findByAliasNormalized(anyString())).thenReturn(Optional.empty());
        when(aliases.save(any(PersonAlias.class))).thenAnswer(i -> {
            saved.add(i.getArgument(0));
            return i.getArgument(0);
        });
        when(profiles.findById(anyString())).thenReturn(Optional.empty());
        when(labels.findForPerson(anyString(), anyString())).thenReturn(List.of());
    }

    @Test
    void movesFilmsKeepsSharedRoleOnceAndRemembersTheOldName() {
        MediaItemPerson ownFilm = link("m1", keep, "ACTOR", null);
        MediaItemPerson sharedOnDup = link("m1", dup, "ACTOR", "Meera");
        MediaItemPerson onlyDup = link("m2", dup, "ACTOR", null);
        when(links.findByPerson_Id("p1")).thenReturn(List.of(ownFilm));
        when(links.findByPerson_Id("p2")).thenReturn(List.of(sharedOnDup, onlyDup));

        PersonMergeService.Result result = service.merge("p1", List.of("p2"), null);

        assertEquals(2, result.movieLinks());
        assertEquals(keep, onlyDup.getPerson());
        assertEquals("Meera", ownFilm.getCharacterName());
        verify(links).delete(sharedOnDup);
        verify(people).deleteAll(List.of(dup));
        assertEquals(1, saved.size());
        assertEquals("a. rao", saved.get(0).getAliasNormalized());
        assertEquals("p1", saved.get(0).getPersonId());
        assertEquals("Asha Rao", keep.getName());
    }

    @Test
    void rekeysAlbumLabelsOntoTheSurvivor() {
        PhotoLabel label = new PhotoLabel();
        label.setCollectionId("c1");
        label.setAlbumPath("a");
        label.setKind("PERSON");
        label.setLabel("A. Rao");
        label.setLabelKey("a. rao");
        label.setPersonId("p2");
        when(labels.findForPerson("p2", "a. rao")).thenReturn(List.of(label));
        when(labels.findByCollectionIdAndAlbumPath("c1", "a")).thenReturn(List.of(label));

        service.merge("p1", List.of("p2"), null);

        assertEquals("p1", label.getPersonId());
        assertEquals("asha rao", label.getLabelKey());
        assertEquals("Asha Rao", label.getLabel());
    }

    @Test
    void renamesSurvivorAndKeepsItsOldNameAsAlias() {
        PersonMergeService.Result result = service.merge("p1", List.of("p2"), "Asha Rao-Menon");

        assertEquals("Asha Rao-Menon", keep.getName());
        assertEquals("asha rao-menon", keep.getNormalizedName());
        assertTrue(saved.stream().anyMatch(a -> a.getAliasNormalized().equals("asha rao")));
        assertEquals(2, result.aliases().size());
    }

    @Test
    void refusesANameAnotherActorHas() {
        Person other = person("p3", "Meera Das");
        when(people.findByNormalizedName("meera das")).thenReturn(Optional.of(other));

        assertThrows(ResponseStatusException.class, () -> service.merge("p1", List.of("p2"), "Meera Das"));
        verify(people, org.mockito.Mockito.never()).deleteAll(any());
    }

    @Test
    void refusesMergingAnActorIntoItself() {
        assertThrows(ResponseStatusException.class, () -> service.merge("p1", List.of("p1"), null));
    }

    private static Person person(String id, String name) {
        Person person = new Person();
        person.setId(id);
        person.setName(name);
        person.setNormalizedName(name.toLowerCase());
        return person;
    }

    private static MediaItemPerson link(String film, Person person, String role, String character) {
        MediaItem item = new MediaItem();
        item.setId(film);
        MediaItemPerson link = new MediaItemPerson();
        link.setMediaItem(item);
        link.setPerson(person);
        link.setRole(role);
        link.setCharacterName(character);
        return link;
    }
}
