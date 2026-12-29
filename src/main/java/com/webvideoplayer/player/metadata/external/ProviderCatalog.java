package com.webvideoplayer.player.metadata.external;

import java.util.stream.Stream;
import java.util.Locale;
import com.webvideoplayer.player.services.impl.MovieImportService;
import com.webvideoplayer.player.entities.ApplicationSetting;
import com.webvideoplayer.player.metadata.MetadataProvider;
import com.webvideoplayer.player.repositories.ApplicationSettingRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The external providers installed on this computer: one folder each, named after
 * its id. Nothing in a folder runs until an administrator approves exactly those
 * files. Nothing here writes to the folders.
 */
@Slf4j
@Service
public class ProviderCatalog {

    private static final int MOST_MANIFEST_BYTES = 64 * 1024;
    private static final int MOST_VALUE_CHARS = 500;

    public enum Status {
        INVALID, DISABLED, NEEDS_SETUP, READY
    }

    /**
     * One folder as it is now. {@code fingerprint} is what an approval must quote,
     * so that what runs is what was looked at.
     */
    public record Installed(
            String id,
            Status status,
            String problem,
            ProviderManifest manifest,
            String fingerprint,
            /* Uploaded and kept encrypted, rather than a folder copied in. */
            boolean uploaded
    ) {
    }

    private final ApplicationSettingRepository settingsRepository;
    private final ProcessRunner runner;
    private final ProviderImages images;
    private final ObjectMapper json;
    private final Path root;

    private final ProviderPackages packages;

    /* Kept between calls, so that the cache, spacing and pauses hold. */
    private final Map<String, ExternalMetadataProvider> running = new ConcurrentHashMap<>();
    private final Map<String, String> runningFingerprint = new ConcurrentHashMap<>();

    @Autowired
    public ProviderCatalog(
            ApplicationSettingRepository settingsRepository,
            ProcessRunner runner,
            ProviderImages images,
            ObjectMapper json,
            @Value("${cinebox.providers.root}") String root
    ) {
        this.settingsRepository = settingsRepository;
        this.runner = runner;
        this.images = images;
        this.json = json;
        this.root = Path.of(root).toAbsolutePath().normalize();

        RunFolders runs = new RunFolders(this.root.resolveSibling("provider-run"));
        runs.removeLeftovers();
        this.packages = new ProviderPackages(settingsRepository, this.root, runs);
    }

    public List<Installed> installed() {
        if (!Files.isDirectory(root)) {
            return List.of();
        }

        List<Installed> found = new ArrayList<>();

        try (DirectoryStream<Path> folders = Files.newDirectoryStream(root)) {
            for (Path folder : folders) {
                if (Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS)
                        && Files.exists(folder.resolve(ProviderManifest.FILE_NAME))) {
                    found.add(look(folder));
                } else if (Files.isRegularFile(folder, LinkOption.NOFOLLOW_LINKS)) {
                    String file = folder.getFileName().toString();
                    // A dot before the extension marks a package set aside by a newer upload.
                    String id = file.endsWith(ProviderPackages.EXTENSION)
                            ? file.substring(0, file.length() - ProviderPackages.EXTENSION.length())
                            : "";
                    if (!id.isEmpty() && !id.contains(".")
                            && !Files.exists(root.resolve(id), LinkOption.NOFOLLOW_LINKS)) {
                        found.add(lookAtPackage(id));
                    }
                }
            }
        } catch (IOException e) {
            log.warn("The providers folder could not be read: {}", e.toString());
        }

        found.sort(Comparator.comparing(Installed::id));
        return found;
    }

    /**
     * Keeps an uploaded provider, encrypted. Nothing runs until it is approved. A newer
     * upload sets the older one aside and needs approving again.
     *
     * @return its id
     * @throws IllegalArgumentException saying what is wrong with the package
     */
    public synchronized String upload(byte[] zip) throws IOException {
        ProviderManifest manifest;

        try {
            Map<String, byte[]> files = ProviderZip.read(zip);
            manifest = ProviderManifest.read(json.readValue(
                    files.get(ProviderManifest.FILE_NAME), Map.class));
        } catch (ProviderZip.Invalid | ProviderManifest.Invalid e) {
            throw new IllegalArgumentException(e.getMessage() + ".");
        } catch (IOException | RuntimeException e) {
            throw new IllegalArgumentException("That isn't a .zip with a valid provider.json in it.");
        }

        if (Files.exists(root.resolve(manifest.id()), LinkOption.NOFOLLOW_LINKS)) {
            throw new IllegalArgumentException("A folder for \"" + manifest.id()
                    + "\" is already in the providers folder. Move it away first.");
        }

        packages.store(manifest.id(), zip);
        running.remove(manifest.id());
        return manifest.id();
    }

    /**
     * Deletes an installed provider for good: its uploaded packages, or the folder it
     * was copied in as. Its approval goes too, so adding it again asks again.
     *
     * @param withData also delete its saved settings and its data folder
     * @return false when no such provider is installed
     * @throws IllegalArgumentException when a folder holds videos, which are never deleted
     */
    public synchronized boolean uninstall(String id, boolean withData) throws IOException {
        // Only a name the listing itself produced is ever turned into a path.
        Optional<Installed> found = find(id);
        if (found.isEmpty()) {
            return false;
        }

        Path folder = root.resolve(id);
        Path data = root.resolveSibling("provider-data").resolve(id);
        boolean copied = Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS);

        // Look at everything first, so a refusal leaves all of it in place.
        if (copied) {
            refuseVideos(folder);
        }
        if (withData && Files.isDirectory(data, LinkOption.NOFOLLOW_LINKS)) {
            refuseVideos(data);
        }

        if (copied) {
            LinkSafeDelete.tree(folder);
        } else {
            packages.delete(id);
        }

        remove(approvalKey(id));
        running.remove(id);

        if (withData) {
            String prefix = settingKey(id, "");
            settingsRepository.findAll().stream()
                    .filter(s -> s.getKey().startsWith(prefix))
                    .toList()
                    .forEach(settingsRepository::delete);
            if (Files.isDirectory(data, LinkOption.NOFOLLOW_LINKS)) {
                LinkSafeDelete.tree(data);
            }
        }

        return true;
    }

    private void refuseVideos(Path folder) throws IOException {
        try (Stream<Path> files = Files.walk(folder)) {
            if (files.anyMatch(file -> {
                String name = String.valueOf(file.getFileName()).toLowerCase(Locale.ROOT);
                return MovieImportService.VIDEO_EXTENSIONS.stream().anyMatch(name::endsWith);
            })) {
                throw new IllegalArgumentException("There is a video file in " + folder
                        + ". CineBox won't delete videos; move it out first.");
            }
        }
    }

    /** Approves the files with this fingerprint. False when they have changed since. */
    public boolean approve(String id, String fingerprint) {
        Optional<Installed> current = find(id);

        if (current.isEmpty() || current.get().status() == Status.INVALID
                || !current.get().fingerprint().equals(fingerprint)) {
            return false;
        }

        store(approvalKey(id), fingerprint);
        return true;
    }

    public void disable(String id) {
        remove(approvalKey(id));
        running.remove(id);
        runningFingerprint.remove(id);
    }

    /**
     * Saves the given settings. A key that is not mentioned keeps its value, and an
     * empty value clears it. Keys the manifest does not declare are ignored.
     */
    public void saveSettings(String id, Map<String, String> values) {
        Installed current = find(id)
                .filter(found -> found.manifest() != null)
                .orElseThrow(() -> new IllegalArgumentException("No such provider: " + id));

        for (ProviderManifest.Setting setting : current.manifest().settings()) {
            if (!values.containsKey(setting.key())) {
                continue;
            }

            String value = values.get(setting.key()) == null
                    ? ""
                    : values.get(setting.key()).trim();

            if (value.isEmpty()) {
                remove(settingKey(id, setting.key()));
                continue;
            }
            if (value.length() > MOST_VALUE_CHARS || !fits(setting, value)) {
                throw new IllegalArgumentException(
                        "That isn't a valid value for " + setting.label() + ".");
            }
            store(settingKey(id, setting.key()), value);
        }
    }

    /** What has been saved for a provider's settings, by key. Includes secrets. */
    public Map<String, String> savedSettings(ProviderManifest manifest) {
        Map<String, String> saved = new LinkedHashMap<>();
        manifest.settings().forEach(setting -> value(settingKey(manifest.id(), setting.key()))
                .ifPresent(found -> saved.put(setting.key(), found)));
        return saved;
    }

    public Path folder() {
        return root;
    }

    /** An approved provider, whether or not it still needs setting up. */
    public Optional<MetadataProvider> provider(String id) {
        return external(id).map(found -> found);
    }

    /** Runs the provider's own check. Throws with the reason when it fails. */
    public void test(String id) {
        external(id)
                .orElseThrow(() -> new IllegalStateException("Approve this provider first."))
                .check();
    }

    private Optional<ExternalMetadataProvider> external(String id) {
        Optional<Installed> current = find(id)
                .filter(found -> found.status() == Status.READY
                        || found.status() == Status.NEEDS_SETUP);

        if (current.isEmpty()) {
            return Optional.empty();
        }

        Installed found = current.get();
        String fingerprint = found.fingerprint();

        if (!fingerprint.equals(runningFingerprint.get(id))) {
            running.remove(id);
            runningFingerprint.put(id, fingerprint);
        }

        return Optional.of(running.computeIfAbsent(id, key -> new ExternalMetadataProvider(
                found.manifest(),
                found.uploaded() ? packages.source(id) : ProviderSource.folder(root.resolve(id)),
                // Beside the providers, so what a provider saves never changes its fingerprint.
                root.resolveSibling("provider-data").resolve(id),
                fingerprint,
                () -> settingsFor(found.manifest()),
                runner,
                images,
                json,
                Clock.systemUTC(),
                Thread::sleep)));
    }

    private Optional<Installed> find(String id) {
        return installed().stream().filter(found -> found.id().equals(id)).findFirst();
    }

    private Installed look(Path folder) {
        String name = folder.getFileName().toString();

        try {
            Path file = folder.resolve(ProviderManifest.FILE_NAME);
            if (Files.size(file) > MOST_MANIFEST_BYTES) {
                return invalid(name, "provider.json is too large");
            }

            ProviderManifest manifest;
            try {
                manifest = ProviderManifest.read(
                        json.readValue(Files.readAllBytes(file), Map.class));
            } catch (ProviderManifest.Invalid e) {
                return invalid(name, e.getMessage());
            } catch (RuntimeException e) {
                return invalid(name, "provider.json is not valid JSON");
            }

            if (!manifest.id().equals(name)) {
                return invalid(name, "The folder must be named after the id, \""
                        + manifest.id() + "\"");
            }

            return described(name, manifest, ProviderFiles.fingerprint(folder), false);

        } catch (IOException e) {
            return invalid(name, e.getMessage());
        }
    }

    private Installed lookAtPackage(String id) {
        try {
            byte[] zip = packages.open(id);
            ProviderManifest manifest = ProviderManifest.read(json.readValue(
                    ProviderZip.read(zip).get(ProviderManifest.FILE_NAME), Map.class));
            return manifest.id().equals(id)
                    ? described(id, manifest, ProviderZip.fingerprint(zip), true)
                    : invalidPackage(id, "The package is not named after its id");
        } catch (IOException | ProviderManifest.Invalid e) {
            return invalidPackage(id, e.getMessage());
        } catch (RuntimeException e) {
            return invalidPackage(id, "The package can't be read");
        }
    }

    private Installed described(String name, ProviderManifest manifest, String fingerprint,
                                boolean uploaded) {
            Optional<String> approval = value(approvalKey(name));
            boolean changed = approval.isPresent() && !approval.get().equals(fingerprint);
            Status status = !approval.map(fingerprint::equals).orElse(false)
                    ? Status.DISABLED
                    : settingsFor(manifest).missing().isEmpty()
                    ? Status.READY
                    : Status.NEEDS_SETUP;

            return new Installed(name, status,
                    changed ? "Its files have changed since you approved it." : null,
                    manifest, fingerprint, uploaded);
    }

    private Installed invalidPackage(String id, String problem) {
        return new Installed(id, Status.INVALID, problem, null, null, true);
    }

    private Installed invalid(String id, String problem) {
        return new Installed(id, Status.INVALID, problem, null, null, false);
    }

    private ExternalMetadataProvider.Settings settingsFor(ProviderManifest manifest) {
        Map<String, Object> values = new LinkedHashMap<>();
        List<String> secrets = new ArrayList<>();
        List<String> missing = new ArrayList<>();

        for (ProviderManifest.Setting setting : manifest.settings()) {
            String value = value(settingKey(manifest.id(), setting.key()))
                    .filter(saved -> fits(setting, saved))
                    .orElse(setting.defaultValue());

            if (value == null || !fits(setting, value)) {
                if (setting.required()) {
                    missing.add(setting.label());
                }
                continue;
            }

            if (setting.secret()) {
                secrets.add(value);
            }
            values.put(setting.key(), switch (setting.type()) {
                case "number" -> Double.valueOf(value);
                case "boolean" -> Boolean.valueOf(value);
                default -> value;
            });
        }

        return new ExternalMetadataProvider.Settings(values, secrets, missing);
    }

    private boolean fits(ProviderManifest.Setting setting, String value) {
        return switch (setting.type()) {
            case "number" -> value.matches("-?\\d{1,12}(\\.\\d{1,6})?");
            case "boolean" -> value.equals("true") || value.equals("false");
            case "select" -> setting.options().contains(value);
            default -> true;
        };
    }

    private static String approvalKey(String id) {
        return "provider." + id + ".approved";
    }

    private static String settingKey(String id, String key) {
        return "provider." + id + ".setting." + key;
    }

    private Optional<String> value(String key) {
        return settingsRepository.findById(key)
                .map(ApplicationSetting::getValue)
                .filter(saved -> !saved.isBlank());
    }

    private void store(String key, String value) {
        ApplicationSetting setting = settingsRepository.findById(key)
                .orElseGet(() -> new ApplicationSetting(key, value));
        setting.setValue(value);
        setting.setUpdatedAt(LocalDateTime.now().toString());
        settingsRepository.save(setting);
    }

    private void remove(String key) {
        settingsRepository.findById(key).ifPresent(settingsRepository::delete);
    }
}
