package com.webvideoplayer.player.backup;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class BackupFilesTest {

    @TempDir
    Path temp;

    @Test
    void clearingAFolderNeverFollowsALinkOutOfIt() throws IOException, InterruptedException {
        Path films = Files.createDirectory(temp.resolve("films"));
        Path film = Files.writeString(films.resolve("film.mkv"), "a film");
        Path folder = Files.createDirectory(temp.resolve("folder"));
        Path link = folder.resolve("link");

        if (File.separatorChar == '\\') {
            assertEquals(0, new ProcessBuilder("cmd", "/c", "mklink", "/J",
                    link.toString(), films.toString()).start().waitFor());
        } else {
            Files.createSymbolicLink(link, films);
        }

        BackupFiles.delete(folder);

        assertFalse(Files.exists(folder));
        assertEquals("a film", Files.readString(film));
    }
}
