package com.webvideoplayer.player.controllers;

import com.webvideoplayer.player.services.impl.MovieImportService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.DosFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Lists folders so a path can be picked instead of typed. Video file names are listed only
 * when asked for, to pick a film to add. This shows the disk outside any collection, so it
 * answers only the computer CineBox runs on.
 */
@RestController
@RequestMapping("/api/v1/folders")
public class FolderController {

    private static final int MAX_ENTRIES = 2000;
    private static final Set<String> LOCAL_NAMES = Set.of("localhost", "127.0.0.1", "::1", "[::1]");

    public record Folder(String name, String path) {
    }

    /** {@code path} is empty at the top, where the drives are listed. */
    public record Listing(String path, String parent, List<Folder> folders, List<Folder> files) {
    }

    @GetMapping
    public Listing list(@RequestParam(defaultValue = "") String path,
                        @RequestParam(defaultValue = "false") boolean videos,
                        HttpServletRequest request) {
        requireThisComputer(request);
        if (path.isBlank()) {
            List<Folder> drives = new ArrayList<>();
            FileSystems.getDefault().getRootDirectories()
                    .forEach(root -> drives.add(new Folder(root.toString(), root.toString())));
            return new Listing("", null, drives, List.of());
        }
        return folder(path, videos);
    }

    private Listing folder(String path, boolean videos) {
        Path dir;
        try {
            dir = Path.of(path);
        } catch (InvalidPathException ex) {
            throw notFound();
        }
        if (!dir.isAbsolute() || !Files.isDirectory(dir)) {
            throw notFound();
        }
        dir = dir.normalize();

        List<Folder> folders = new ArrayList<>();
        List<Folder> files = new ArrayList<>();
        try (DirectoryStream<Path> children = Files.newDirectoryStream(dir)) {
            for (Path child : children) {
                if (folders.size() + files.size() >= MAX_ENTRIES) {
                    break;
                }
                if (Files.isDirectory(child)) {
                    if (!hidden(child)) {
                        folders.add(new Folder(child.getFileName().toString(), child.toString()));
                    }
                } else if (videos && isVideo(child) && !hidden(child)) {
                    files.add(new Folder(child.getFileName().toString(), child.toString()));
                }
            }
        } catch (IOException | DirectoryIteratorException ex) {
            throw notFound();
        }
        folders.sort(Comparator.comparing(Folder::name, String.CASE_INSENSITIVE_ORDER));
        files.sort(Comparator.comparing(Folder::name, String.CASE_INSENSITIVE_ORDER));
        Path parent = dir.getParent();
        return new Listing(dir.toString(), parent == null ? "" : parent.toString(), folders, files);
    }

    private static boolean isVideo(Path file) {
        String name = file.getFileName().toString();
        int dot = name.lastIndexOf('.');
        return dot > 0 && MovieImportService.VIDEO_EXTENSIONS.contains(name.substring(dot).toLowerCase(Locale.ROOT))
                && Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS);
    }

    private static boolean hidden(Path dir) {
        String name = dir.getFileName().toString();
        if (name.startsWith(".") || name.startsWith("$")) {
            return true;
        }
        try {
            DosFileAttributes attributes =
                    Files.readAttributes(dir, DosFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            return attributes.isHidden() || attributes.isSystem();
        } catch (IOException | UnsupportedOperationException ex) {
            return false;
        }
    }

    /** Refuses other devices, and web pages from elsewhere open in this computer's browser. */
    static void requireThisComputer(HttpServletRequest request) {
        boolean local;
        try {
            local = InetAddress.getByName(request.getRemoteAddr()).isLoopbackAddress()
                    && LOCAL_NAMES.contains(request.getServerName());
            String origin = request.getHeader("Origin");
            if (local && origin != null) {
                String host = URI.create(origin).getHost();
                local = host != null && LOCAL_NAMES.contains(host);
            }
        } catch (IOException | IllegalArgumentException ex) {
            local = false;
        }
        if (!local) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Browsing works only on the computer running CineBox. Type the path instead.");
        }
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "That folder cannot be opened");
    }
}
