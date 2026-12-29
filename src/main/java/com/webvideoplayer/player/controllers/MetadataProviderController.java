package com.webvideoplayer.player.controllers;

import com.webvideoplayer.player.metadata.MetadataProviderException;
import com.webvideoplayer.player.metadata.external.ProviderCatalog;
import com.webvideoplayer.player.metadata.external.ProviderManifest;
import com.webvideoplayer.player.tmdb.TmdbMetadataProvider;
import com.webvideoplayer.player.utils.LocalRequest;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The metadata providers, for an administrator. Approving one lets its program run,
 * so that is allowed only on the computer CineBox runs on. Secrets are never sent back.
 */
@RestController
@RequestMapping("/api/v1/metadata-providers")
@RequiredArgsConstructor
public class MetadataProviderController {

    private final ProviderCatalog catalog;
    private final TmdbMetadataProvider tmdb;

    /* Why the last test of a provider failed; forgotten when anything about it changes. */
    private final Map<String, String> failedTests = new ConcurrentHashMap<>();

    public enum Status {
        READY, NEEDS_SETUP, ERROR, DISABLED, INVALID
    }

    public record Setting(String key, String label, String type, boolean required,
                          String defaultValue, String help, List<String> options,
                          String value, boolean saved) {
    }

    public record Provider(String id, String name, String version, boolean builtIn, Status status,
                           String problem, List<String> searchFields, List<String> command,
                           String fingerprint, List<Setting> settings, boolean uploaded) {
    }

    /** {@code folder} is where providers go; told only to the computer CineBox runs on. */
    public record Providers(boolean local, String folder, List<Provider> providers) {
    }

    public record ApproveRequest(String fingerprint) {
    }

    public record SettingsRequest(Map<String, String> values) {
    }

    @GetMapping
    public Providers list(HttpServletRequest request) {
        boolean local = LocalRequest.fromThisComputer(request);
        List<Provider> providers = new ArrayList<>();

        String tmdbProblem = tmdb.notReadyReason().orElse(null);
        providers.add(new Provider(tmdb.id(), tmdb.name(), null, true,
                tmdbProblem == null ? Status.READY : Status.NEEDS_SETUP, null,
                List.of("title", "year", "id"), List.of(), null, List.of(), false));

        for (ProviderCatalog.Installed found : catalog.installed()) {
            providers.add(describe(found, local));
        }

        return new Providers(local, local ? catalog.folder().toString() : null, providers);
    }

    /** What an upload made, with the list as it now is. */
    public record Uploaded(String id, Providers list) {
    }

    /** Takes a provider's .zip. It is stored encrypted and runs only once approved. */
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Uploaded upload(@RequestParam("file") MultipartFile file, HttpServletRequest request) {
        if (!LocalRequest.fromThisComputer(request)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Add providers on the computer CineBox runs on.");
        }
        try {
            String id = catalog.upload(file.getBytes());
            failedTests.remove(id);
            return new Uploaded(id, list(request));
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR,
                    "CineBox couldn't save that provider.");
        }
    }

    /** Deletes an added provider; its settings and data only when asked. */
    @DeleteMapping("/{id}")
    public Providers remove(@PathVariable String id,
                            @RequestParam(defaultValue = "false") boolean data,
                            HttpServletRequest request) {
        if (!LocalRequest.fromThisComputer(request)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Remove providers on the computer CineBox runs on.");
        }
        try {
            if (!catalog.uninstall(id, data)) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No such provider.");
            }
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, e.getMessage());
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR,
                    "CineBox couldn't remove all of that provider. Close anything using it and try again.");
        }
        failedTests.remove(id);
        return list(request);
    }

    @PostMapping("/{id}/approve")
    public Providers approve(@PathVariable String id, @RequestBody ApproveRequest body,
                             HttpServletRequest request) {
        if (!LocalRequest.fromThisComputer(request)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Approve providers on the computer CineBox runs on.");
        }
        if (body.fingerprint() == null || !catalog.approve(id, body.fingerprint())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Its files changed while you were looking. Check them and approve again.");
        }
        failedTests.remove(id);
        return list(request);
    }

    @PostMapping("/{id}/disable")
    public Providers disable(@PathVariable String id, HttpServletRequest request) {
        catalog.disable(id);
        failedTests.remove(id);
        return list(request);
    }

    @PutMapping("/{id}/settings")
    public Providers settings(@PathVariable String id, @RequestBody SettingsRequest body,
                              HttpServletRequest request) {
        if (body.values() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "There is nothing to save.");
        }
        try {
            catalog.saveSettings(id, body.values());
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        }
        failedTests.remove(id);
        return list(request);
    }

    /** Runs the provider's own check. The outcome shows as its status. */
    @PostMapping("/{id}/test")
    public Providers test(@PathVariable String id, HttpServletRequest request) {
        try {
            catalog.test(id);
            failedTests.remove(id);
        } catch (IllegalStateException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        } catch (MetadataProviderException e) {
            failedTests.put(id, e.getMessage());
        }
        return list(request);
    }

    /** These messages are written for users, so they are passed on. */
    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, Object>> handleStatus(ResponseStatusException e) {
        return ResponseEntity.status(e.getStatusCode()).body(Map.of(
                "status", e.getStatusCode().value(),
                "message", e.getReason() == null ? "" : e.getReason()));
    }

    private Provider describe(ProviderCatalog.Installed found, boolean local) {
        ProviderManifest manifest = found.manifest();

        if (manifest == null) {
            return new Provider(found.id(), found.id(), null, false, Status.INVALID,
                    found.problem(), List.of(), List.of(), null, List.of(), false);
        }

        Status status = Status.valueOf(found.status().name());
        String problem = found.problem();

        if (status == Status.READY && failedTests.containsKey(found.id())) {
            status = Status.ERROR;
            problem = failedTests.get(found.id());
        }

        Map<String, String> saved = catalog.savedSettings(manifest);
        List<Setting> settings = manifest.settings().stream()
                .map(s -> new Setting(s.key(), s.label(), s.type(), s.required(),
                        s.secret() ? null : s.defaultValue(), s.help(), s.options(),
                        s.secret() ? null : saved.get(s.key()), saved.containsKey(s.key())))
                .toList();

        return new Provider(manifest.id(), manifest.name(), manifest.version(), false, status,
                problem, List.copyOf(manifest.searchFields()),
                local ? manifest.command() : List.of(), found.fingerprint(), settings,
                found.uploaded());
    }
}
