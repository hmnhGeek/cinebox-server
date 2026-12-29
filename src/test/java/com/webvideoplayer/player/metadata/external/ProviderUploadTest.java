package com.webvideoplayer.player.metadata.external;

import com.webvideoplayer.player.entities.ApplicationSetting;
import com.webvideoplayer.player.metadata.MetadataProvider;
import com.webvideoplayer.player.metadata.SearchQuery;
import com.webvideoplayer.player.repositories.ApplicationSettingRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.ObjectMapper;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Uploaded providers: kept encrypted, readable only while they run. */
class ProviderUploadTest {

    @TempDir
    Path temp;

    private final Map<String, ApplicationSetting> saved = new HashMap<>();
    private ProviderCatalog catalog;
    private Path providers;

    @BeforeEach
    void setUp() {
        providers = temp.resolve("providers");

        ApplicationSettingRepository settings = mock(ApplicationSettingRepository.class);
        when(settings.findAll()).thenAnswer(call -> List.copyOf(saved.values()));
        doAnswer(call -> saved.remove(call.<ApplicationSetting>getArgument(0).getKey()))
                .when(settings).delete(any());
        when(settings.findById(anyString()))
                .thenAnswer(call -> Optional.ofNullable(saved.get(call.<String>getArgument(0))));
        when(settings.save(any())).thenAnswer(call -> {
            ApplicationSetting setting = call.getArgument(0);
            saved.put(setting.getKey(), setting);
            return setting;
        });

        catalog = new ProviderCatalog(settings, new ProcessRunner(), new ProviderImages(),
                new ObjectMapper(), providers.toString());
    }

    @Test
    void keepsThePackageEncryptedAndSetsAnOlderOneAside() throws IOException {
        catalog.upload(sample("sample", "print('one')"));

        byte[] stored = Files.readAllBytes(providers.resolve("sample.cbp"));
        assertFalse(new String(stored, StandardCharsets.ISO_8859_1).contains("main.py"));
        ProviderCatalog.Installed found = catalog.installed().getFirst();
        assertTrue(found.uploaded());
        assertEquals(ProviderCatalog.Status.DISABLED, found.status());
        assertTrue(catalog.approve("sample", found.fingerprint()));

        catalog.upload(sample("sample", "print('two')"));

        assertEquals(1, catalog.installed().size());
        assertTrue(catalog.installed().getFirst().problem().contains("changed"));
        assertEquals(2, count(providers));
    }

    @Test
    void runsFromAReadableCopyThatIsGoneAfterwards() throws IOException {
        assumeTrue(hasPython(), "Python is not installed here");
        // Zipped as a folder, which is how people usually do it.
        catalog.upload(zip(Map.of(
                "outer/provider.json", manifest("sample"),
                "outer/main.py", "print('{\"results\": [{\"id\": \"1\", \"title\": \"found\"}]}')\n")));
        catalog.approve("sample", catalog.installed().getFirst().fingerprint());
        MetadataProvider provider = catalog.provider("sample").orElseThrow();

        assertEquals("found",
                provider.search(SearchQuery.of("x", null, null)).getFirst().title());
        assertEquals(0, count(temp.resolve("provider-run")));
    }

    @Test
    void refusesWhatIsNotAProvider() throws IOException {
        for (byte[] bad : List.of(
                "not a zip".getBytes(),
                zip(Map.of("main.py", "x")),
                zip(Map.of("provider.json", manifest("sample"), "../escape.py", "x")),
                zip(Map.of("provider.json", manifest("sample"), "C:/escape.py", "x")))) {
            assertThrows(IllegalArgumentException.class, () -> catalog.upload(bad));
        }
        assertTrue(catalog.installed().isEmpty());
    }

    @Test
    void removingACopyNeverFollowsALinkOutOfIt() throws Exception {
        Path films = Files.createDirectory(temp.resolve("films"));
        Path film = Files.writeString(films.resolve("film.mkv"), "a film");
        RunFolders runs = new RunFolders(temp.resolve("provider-run"));
        Path copy = runs.create(Map.of("main.py", "x".getBytes()));
        Path link = copy.resolve("link");

        if (java.io.File.separatorChar == '\\') {
            assertEquals(0, new ProcessBuilder("cmd", "/c", "mklink", "/J",
                    link.toString(), films.toString()).start().waitFor());
        } else {
            Files.createSymbolicLink(link, films);
        }

        runs.remove(copy);

        assertFalse(Files.exists(copy));
        assertEquals("a film", Files.readString(film));
        assertThrows(IllegalArgumentException.class, () -> runs.remove(films));
    }

    @Test
    void removingDeletesEveryPackageAndKeepsSettingsUnlessAsked() throws IOException {
        catalog.upload(sample("sample", "print('one')"));
        catalog.upload(sample("sample", "print('two')"));
        catalog.upload(sample("sample-two", "print('other')"));
        saved.put("provider.sample.setting.apiKey",
                new ApplicationSetting("provider.sample.setting.apiKey", "k"));
        catalog.approve("sample", catalog.installed().stream()
                .filter(p -> p.id().equals("sample")).findFirst().orElseThrow().fingerprint());

        assertTrue(catalog.uninstall("sample", false));

        assertEquals(1, count(providers));
        assertFalse(saved.containsKey("provider.sample.approved"));
        assertTrue(saved.containsKey("provider.sample.setting.apiKey"));
        assertFalse(catalog.uninstall("sample", false));
        assertFalse(catalog.uninstall("../providers", false));

        catalog.upload(sample("sample", "print('one')"));
        assertTrue(catalog.uninstall("sample", true));
        assertFalse(saved.containsKey("provider.sample.setting.apiKey"));
    }

    @Test
    void removingACopiedFolderRefusesWhileAVideoIsInIt() throws IOException {
        Path folder = Files.createDirectories(providers.resolve("sample"));
        Files.writeString(folder.resolve("provider.json"), manifest("sample"));
        Path film = Files.writeString(folder.resolve("Film.MKV"), "a film");

        assertThrows(IllegalArgumentException.class, () -> catalog.uninstall("sample", false));
        assertTrue(Files.exists(folder.resolve("provider.json")));

        Files.move(film, temp.resolve("Film.MKV"));
        assertTrue(catalog.uninstall("sample", false));
        assertFalse(Files.exists(folder));
    }

    private static String manifest(String id) {
        return """
                {"id":"%s","name":"Sample","version":"1","protocolVersion":1,
                 "command":["python","main.py"],"kinds":["movie"],"searchFields":["title"]}
                """.formatted(id);
    }

    private static byte[] sample(String id, String code) throws IOException {
        return zip(Map.of("provider.json", manifest(id), "main.py", code));
    }

    private static byte[] zip(Map<String, String> files) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream out = new ZipOutputStream(bytes)) {
            for (var file : new LinkedHashMap<>(files).entrySet()) {
                out.putNextEntry(new ZipEntry(file.getKey()));
                out.write(file.getValue().getBytes(StandardCharsets.UTF_8));
            }
        }
        return bytes.toByteArray();
    }

    private static long count(Path folder) throws IOException {
        try (Stream<Path> files = Files.list(folder)) {
            return files.count();
        }
    }

    private static boolean hasPython() {
        try {
            return new ProcessBuilder("python", "--version").start().waitFor() == 0;
        } catch (IOException | InterruptedException e) {
            return false;
        }
    }
}
