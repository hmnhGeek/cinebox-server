package com.webvideoplayer.player.metadata.external;

import com.webvideoplayer.player.entities.ApplicationSetting;
import com.webvideoplayer.player.metadata.MetadataProvider;
import com.webvideoplayer.player.metadata.MetadataProviderException;
import com.webvideoplayer.player.metadata.MetadataProviderException.Code;
import com.webvideoplayer.player.metadata.MovieDetails;
import com.webvideoplayer.player.metadata.SearchQuery;
import com.webvideoplayer.player.metadata.SearchResult;
import com.webvideoplayer.player.repositories.ApplicationSettingRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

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

/** Runs real provider processes against the catalog. */
class ProviderCatalogTest {

    @TempDir
    Path temp;

    private final Map<String, ApplicationSetting> saved = new HashMap<>();
    private ProviderCatalog catalog;
    private Path providers;

    @BeforeEach
    void setUp() throws IOException {
        providers = Files.createDirectory(temp.resolve("providers"));

        ApplicationSettingRepository settings = mock(ApplicationSettingRepository.class);
        when(settings.findById(anyString()))
                .thenAnswer(call -> Optional.ofNullable(saved.get(call.<String>getArgument(0))));
        when(settings.save(any())).thenAnswer(call -> {
            ApplicationSetting setting = call.getArgument(0);
            saved.put(setting.getKey(), setting);
            return setting;
        });
        doAnswer(call -> saved.remove(call.<ApplicationSetting>getArgument(0).getKey()))
                .when(settings).delete(any());

        catalog = new ProviderCatalog(settings, new ProcessRunner(), new ProviderImages(),
                new ObjectMapper(), providers.toString());
    }

    @Test
    void nothingRunsUntilTheExactFilesAreApproved() throws IOException {
        Path folder = javaProvider("sample", "");

        assertEquals(ProviderCatalog.Status.DISABLED, only().status());
        assertTrue(catalog.provider("sample").isEmpty());
        assertFalse(catalog.approve("sample", "not what was looked at"));

        MetadataProvider provider = approve("sample");
        assertEquals("42", search(provider, "ok").getFirst().id());

        Files.writeString(folder.resolve("extra.txt"), "new file");

        assertEquals(ProviderCatalog.Status.DISABLED, only().status());
        assertTrue(catalog.provider("sample").isEmpty());
        assertTrue(only().problem().contains("changed"));
        // Even the object obtained before the change refuses to run.
        assertEquals(Code.NOT_READY, failure(() -> search(provider, "again")).getCode());
        assertEquals(1, runs("sample"));
    }

    @Test
    void searchesAndReadsDetails() throws IOException {
        javaProvider("sample", "");
        MetadataProvider provider = approve("sample");

        SearchResult result = search(provider, "ok").getFirst();
        assertEquals("千と千尋", result.title());
        assertEquals(1999, result.year());
        // The studio is not among its search fields, so it was not sent.
        assertTrue(result.overview().contains("studio=false"));

        MovieDetails movie = provider.details("42");
        assertEquals("A Film", movie.title(), "characters XML cannot hold are dropped");
        assertEquals(90, movie.runtimeMinutes());
        assertEquals(List.of("Drama"), movie.genres());
        assertEquals("Somebody", movie.actors().getFirst().role());
        assertEquals(null, movie.tagline());

        catalog.test("sample");
    }

    @Test
    void sendsSettingsAndAsksForMissingOnes() throws IOException {
        javaProvider("sample", ",\"settings\":[{\"key\":\"apiKey\",\"label\":\"API key\","
                + "\"type\":\"secret\",\"required\":true}]");
        MetadataProvider provider = approve("sample");

        assertEquals(ProviderCatalog.Status.NEEDS_SETUP, only().status());
        assertTrue(provider.notReadyReason().orElseThrow().contains("API key"));
        assertEquals(Code.NOT_READY, failure(() -> search(provider, "ok")).getCode());

        catalog.saveSettings("sample", Map.of("apiKey", "s3cret", "undeclared", "x"));

        assertEquals(ProviderCatalog.Status.READY, only().status());
        assertTrue(search(provider, "ok").getFirst().overview().contains("key=true"));
        assertFalse(saved.containsKey("provider.sample.setting.undeclared"));

        catalog.saveSettings("sample", Map.of("apiKey", ""));
        assertEquals(ProviderCatalog.Status.NEEDS_SETUP, only().status());
    }

    @Test
    void reportsEveryKindOfFailure() throws IOException {
        javaProvider("sample", "");
        approve("sample");

        assertEquals(Code.CRASHED, failureOf("crash"));
        assertEquals(Code.BAD_RESPONSE, failureOf("garbage"));
        assertEquals(Code.BAD_RESPONSE, failureOf("huge"));
        assertEquals(Code.BAD_RESPONSE, failureOf("badyear"));
        assertEquals(Code.BAD_RESPONSE, failureOf("badid"));
    }

    @Test
    void honoursHowLongASourceAsksToBeLeftAlone() throws IOException {
        javaProvider("sample", "");
        MetadataProvider provider = approve("sample");

        MetadataProviderException limited = failure(() -> search(provider, "rate"));
        assertEquals(Code.RATE_LIMITED, limited.getCode());
        assertEquals(60, limited.getRetryAfterSeconds());

        // Paused: nothing runs, whatever is asked.
        assertEquals(Code.RATE_LIMITED, failure(() -> search(provider, "ok")).getCode());
        assertEquals(1, runs("sample"));
    }

    @Test
    void retriesAShortWaitQuietlyAndRemembersAnswers() throws IOException {
        javaProvider("sample", "");
        MetadataProvider provider = approve("sample");

        search(provider, "ok");
        search(provider, "ok");
        assertEquals(1, runs("sample"), "the second answer came from memory");

        assertEquals(Code.RATE_LIMITED, failure(() -> search(provider, "brief")).getCode());
        assertEquals(4, runs("sample"), "one attempt and two quiet retries");
    }

    @Test
    void pausesAfterRepeatedFailures() throws IOException {
        javaProvider("sample", "");
        MetadataProvider provider = approve("sample");

        for (int i = 0; i < 3; i++) {
            failureOf("garbage");
        }
        failure(() -> search(provider, "ok"));

        assertEquals(3, runs("sample"));
    }

    @Test
    void passesNothingElseOfItsEnvironment() throws IOException {
        javaProvider("sample", "");
        assertEquals("clean", search(approve("sample"), "env").getFirst().title());
    }

    @Test
    void saysWhatIsMissing() throws IOException {
        manifest("sample", "[\"no-such-interpreter\"]", "");
        approve("sample");

        MetadataProviderException missing = failure(
                () -> search(catalog.provider("sample").orElseThrow(), "ok"));
        assertEquals(Code.NOT_INSTALLED, missing.getCode());
        assertTrue(missing.getMessage().contains("no-such-interpreter"));
    }

    @Test
    void explainsABrokenManifest() throws IOException {
        manifest("sample", "[]", "");
        manifest("other-name", "[\"x\"]", "");
        Files.writeString(providers.resolve("other-name").resolve("provider.json"), "{");

        List<ProviderCatalog.Installed> found = catalog.installed();
        assertEquals("provider.json is not valid JSON", found.getFirst().problem());
        assertTrue(found.get(1).problem().contains("command"));
        assertTrue(found.stream().allMatch(f -> f.status() == ProviderCatalog.Status.INVALID));
    }

    @Test
    void stopsASlowProviderAndWhatItStarted() throws Exception {
        assumeTrue(hasPython(), "Python is not installed here");
        Path folder = manifest("sample", "[\"python\",\"main.py\"]", "");
        Path marker = temp.resolve("child-survived");
        Files.writeString(folder.resolve("main.py"), """
                import subprocess, sys, time
                subprocess.Popen([sys.executable, "-c",
                    "import time; time.sleep(6); open(r'%s', 'w').close()"])
                time.sleep(60)
                """.formatted(marker.toString().replace('\\', '/')));

        MetadataProviderException slow = assertThrows(MetadataProviderException.class,
                () -> new ProcessRunner().run(List.of("python", "main.py"), folder,
                        temp.resolve("data"), "{}".getBytes(), java.time.Duration.ofSeconds(3)));

        assertEquals(Code.TIMEOUT, slow.getCode());
        Thread.sleep(6_000);
        assertFalse(Files.exists(marker));
    }

    @Test
    void worksWithAPythonProviderIncludingNonEnglishText() throws IOException {
        assumeTrue(hasPython(), "Python is not installed here");
        Path folder = manifest("py-sample", "[\"python\",\"main.py\"]", "");
        Files.writeString(folder.resolve("main.py"), """
                import json, sys
                request = json.load(sys.stdin)
                title = request["query"]["title"]
                json.dump({"results": [{"id": "1", "title": title}]}, sys.stdout, ensure_ascii=False)
                """);

        assertEquals("千と千尋の神隠し",
                search(approve("py-sample"), "千と千尋の神隠し").getFirst().title());
        assertFalse(Files.exists(folder.resolve("__pycache__")));
    }

    @Test
    void eitherPythonNameFindsPython() throws IOException {
        assumeTrue(hasPython(), "Python is not installed here");

        for (String name : List.of("python", "python3")) {
            Path folder = manifest("uses-" + name, "[\"" + name + "\",\"main.py\"]", "");
            Files.writeString(folder.resolve("main.py"),
                    "print('{\"results\": [{\"id\": \"1\", \"title\": \"found\"}]}')\n");

            assertEquals("found", search(approve("uses-" + name), "x").getFirst().title());
        }
    }

    /* ------------------------------------------------------------- */

    private Path javaProvider(String id, String more) throws IOException {
        String java = Path.of(System.getProperty("java.home"), "bin", "java")
                .toString().replace('\\', '/');
        Path folder = manifest(id, "[\"" + java + exe()
                + "\",\"Provider.java\"]", more);
        Files.copy(Path.of("src/test/resources/providers/Provider.java"),
                folder.resolve("Provider.java"));
        return folder;
    }

    private static String exe() {
        return java.io.File.separatorChar == '\\' ? ".exe" : "";
    }

    private Path manifest(String id, String command, String more) throws IOException {
        Path folder = Files.createDirectory(providers.resolve(id));
        Files.writeString(folder.resolve("provider.json"), """
                {"id":"%s","name":"Sample","version":"1","protocolVersion":1,
                 "command":%s,"kinds":["movie"],"searchFields":["title","year"]%s}
                """.formatted(id, command, more));
        return folder;
    }

    private ProviderCatalog.Installed only() {
        return catalog.installed().getFirst();
    }

    private MetadataProvider approve(String id) {
        ProviderCatalog.Installed found = catalog.installed().stream()
                .filter(f -> f.id().equals(id)).findFirst().orElseThrow();
        assertTrue(catalog.approve(id, found.fingerprint()), found.problem());
        return catalog.provider(id).orElseThrow();
    }

    private List<SearchResult> search(MetadataProvider provider, String title) {
        return provider.search(new SearchQuery(title, null, "file.mkv", null, null,
                List.of(), List.of(), "A studio", List.of(), List.of(), null, null));
    }

    private MetadataProviderException failure(Runnable call) {
        return assertThrows(MetadataProviderException.class, call::run);
    }

    /* A fresh catalog entry each time, so that one failure's pause does not hide the next. */
    private Code failureOf(String title) {
        MetadataProvider provider = catalog.provider("sample").orElseThrow();
        return failure(() -> search(provider, title)).getCode();
    }

    private int runs(String id) throws IOException {
        Path runs = temp.resolve("provider-data").resolve(id).resolve("runs");
        return Files.exists(runs) ? (int) Files.size(runs) : 0;
    }

    private static boolean hasPython() {
        try {
            return new ProcessBuilder("python", "--version").start().waitFor() == 0;
        } catch (IOException | InterruptedException e) {
            return false;
        }
    }
}
