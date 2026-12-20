package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.config.PersonProfileStorageProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PersonProfileRemoveTest {

    @TempDir
    Path root;

    @Test
    void removesOnlyThatActorsPictures() throws IOException {
        Files.createFile(root.resolve(".cinebox-profile-storage"));
        Path actor = Files.createDirectory(root.resolve("actor-1"));
        Path other = Files.createDirectory(root.resolve("actor-2"));
        Files.writeString(actor.resolve("profile.cbx"), "x");
        Files.writeString(actor.resolve("hero.jpg"), "x");
        Files.writeString(actor.resolve("notes.txt"), "mine");
        Files.writeString(other.resolve("profile.cbx"), "x");

        PersonProfileStorageProperties properties = new PersonProfileStorageProperties();
        properties.setRoot(root);
        properties.setMarkerFileName(".cinebox-profile-storage");

        new PersonProfileStorageService(properties, null).remove("actor-1");

        assertFalse(Files.exists(actor.resolve("profile.cbx")));
        assertFalse(Files.exists(actor.resolve("hero.jpg")));
        assertTrue(Files.exists(actor.resolve("notes.txt")));
        assertTrue(Files.exists(other.resolve("profile.cbx")));
    }
}
