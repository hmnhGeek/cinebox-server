package com.webvideoplayer.player.controllers;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class FolderControllerTest {

    private final FolderController controller = new FolderController();

    @TempDir
    Path temp;

    private static MockHttpServletRequest from(String address, String server, String origin) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr(address);
        request.setServerName(server);
        if (origin != null) {
            request.addHeader("Origin", origin);
        }
        return request;
    }

    @Test
    void listsOnlyVisibleFolders() throws IOException {
        Files.createDirectory(temp.resolve("Movies"));
        Files.createDirectory(temp.resolve(".hidden"));
        Files.createFile(temp.resolve("note.txt"));

        var listing = controller.list(temp.toString(),
                from("127.0.0.1", "localhost", "http://localhost:5173"));

        assertEquals(List.of("Movies"), listing.folders().stream().map(FolderController.Folder::name).toList());
    }

    @Test
    void refusesOtherDevicesAndOtherWebSites() {
        for (MockHttpServletRequest request : List.of(
                from("192.168.1.20", "192.168.1.10", null),
                from("127.0.0.1", "localhost", "https://example.com"),
                from("127.0.0.1", "example.com", null))) {
            assertThrows(ResponseStatusException.class, () -> controller.list(temp.toString(), request));
        }
    }
}
