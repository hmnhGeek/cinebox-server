package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.config.PersonProfileStorageProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.server.ResponseStatusException;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class PersonProfileEncryptionTest {

    @TempDir
    Path temp;

    PersonProfileStorageService service;
    Path root;

    @BeforeEach
    void setUp() throws Exception {
        root = Files.createDirectory(temp.resolve("profiles"));
        Files.writeString(root.resolve(".cinebox-profile-storage"), "x");
        PersonProfileStorageProperties props = new PersonProfileStorageProperties();
        props.setRoot(root);
        props.setKeyFile(temp.resolve("keys").resolve("k.key"));
        service = new PersonProfileStorageService(props, new ProfileImageCipher(props));
    }

    private static byte[] png() throws Exception {
        BufferedImage img = new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }

    @Test
    void storedFileIsEncryptedAndRoundTrips() throws Exception {
        byte[] image = png();
        String stored = service.store("actor-1", "profile",
                new MockMultipartFile("file", "a.png", "image/png", image));

        Path onDisk = root.resolve(stored);
        byte[] raw = Files.readAllBytes(onDisk);
        assertTrue(stored.endsWith(".cbx"));
        assertFalse(contains(raw, new byte[]{(byte) 0x89, 'P', 'N', 'G'}));
        assertFalse(contains(raw, image));

        var decrypted = service.read(stored);
        assertEquals("image/png", decrypted.contentType());
        assertArrayEquals(image, decrypted.bytes());
        assertFalse(Files.exists(temp.resolve("keys").resolve("k.key.tmp")));
    }

    @Test
    void tamperedFileIsRejected() throws Exception {
        String stored = service.store("actor-1", "profile",
                new MockMultipartFile("file", "a.png", "image/png", png()));
        Path onDisk = root.resolve(stored);
        byte[] raw = Files.readAllBytes(onDisk);
        raw[raw.length - 5] ^= 1;
        Files.write(onDisk, raw);
        assertThrows(ResponseStatusException.class, () -> service.read(stored));
    }

    @Test
    void fileCopiedToAnotherActorIsRejected() throws Exception {
        String stored = service.store("actor-1", "profile",
                new MockMultipartFile("file", "a.png", "image/png", png()));
        Files.createDirectory(root.resolve("actor-2"));
        Files.copy(root.resolve(stored), root.resolve("actor-2/profile.cbx"));
        assertThrows(ResponseStatusException.class,
                () -> service.read("actor-2/profile.cbx"));
    }

    @Test
    void legacyPlaintextIsEncryptedAndRemoved() throws Exception {
        byte[] image = png();
        Path dir = Files.createDirectory(root.resolve("actor-9"));
        Files.write(dir.resolve("hero.png"), image);

        assertTrue(service.exists("actor-9/hero.png"));
        assertEquals(1, service.migrateAllLegacy());

        assertFalse(Files.exists(dir.resolve("hero.png")));
        assertTrue(Files.exists(dir.resolve("hero.cbx")));
        assertArrayEquals(image, service.read("actor-9/hero.png").bytes());
    }

    @Test
    void lostKeyIsNotSilentlyReplaced() throws Exception {
        String stored = service.store("actor-1", "profile",
                new MockMultipartFile("file", "a.png", "image/png", png()));
        PersonProfileStorageProperties props = new PersonProfileStorageProperties();
        props.setRoot(root);
        props.setKeyFile(temp.resolve("other").resolve("k.key"));
        var fresh = new PersonProfileStorageService(props, new ProfileImageCipher(props));
        assertThrows(ResponseStatusException.class, () -> fresh.read(stored));
        assertFalse(Files.exists(temp.resolve("other").resolve("k.key")));
    }

    private static boolean contains(byte[] hay, byte[] needle) {
        outer:
        for (int i = 0; i <= hay.length - needle.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (hay[i + j] != needle[j]) continue outer;
            }
            return true;
        }
        return false;
    }
}
