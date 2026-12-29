package com.webvideoplayer.player.metadata.external;

import com.webvideoplayer.player.entities.ApplicationSetting;
import com.webvideoplayer.player.metadata.MetadataProvider;
import com.webvideoplayer.player.metadata.MovieDetails;
import com.webvideoplayer.player.metadata.SearchQuery;
import com.webvideoplayer.player.metadata.SearchResult;
import com.webvideoplayer.player.repositories.ApplicationSettingRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Not a test: tries a provider folder by hand, with settings held in memory. Runs only
 * when -Dprovider.dir names one, for example
 * {@code mvnw test -Dtest=ProviderTryout -Dprovider.dir=... -Dprovider.title=...}.
 * The answer and the poster are written to target/provider-tryout.
 */
@EnabledIfSystemProperty(named = "provider.dir", matches = ".+")
class ProviderTryout {

    @TempDir
    Path temp;

    @Test
    void tryProvider() throws IOException {
        // Written to a file: the build would re-encode anything printed here.
        // Always inside the build folder, so it can never overwrite a film's own poster.
        Path output = Files.createDirectories(Path.of("target", "provider-tryout").toAbsolutePath());
        try (PrintStream out = new PrintStream(
                output.resolve("result.txt").toFile(), StandardCharsets.UTF_8)) {
            tryProvider(out, output);
        }
    }

    private void tryProvider(PrintStream out, Path output) throws IOException {
        Path source = Path.of(System.getProperty("provider.dir")).toAbsolutePath().normalize();
        String id = source.getFileName().toString();

        // A copy, so that what the provider saves or compiles never lands in your folder.
        Path providers = Files.createDirectory(temp.resolve("providers"));
        try (Stream<Path> files = Files.walk(source)) {
            for (Path file : files.toList()) {
                Path target = providers.resolve(id).resolve(source.relativize(file).toString());
                if (Files.isDirectory(file)) {
                    Files.createDirectories(target);
                } else {
                    Files.copy(file, target);
                }
            }
        }

        Map<String, ApplicationSetting> saved = new HashMap<>();
        ApplicationSettingRepository settings = mock(ApplicationSettingRepository.class);
        when(settings.findById(anyString()))
                .thenAnswer(call -> Optional.ofNullable(saved.get(call.<String>getArgument(0))));
        when(settings.save(any())).thenAnswer(call -> {
            ApplicationSetting setting = call.getArgument(0);
            saved.put(setting.getKey(), setting);
            return setting;
        });

        ProviderCatalog catalog = new ProviderCatalog(settings, new ProcessRunner(),
                new ProviderImages(), new ObjectMapper(), providers.toString());

        ProviderCatalog.Installed found = catalog.installed().stream().findFirst().orElseThrow();
        out.println("\n=== " + found.id() + ": " + found.status()
                + (found.problem() == null ? "" : " - " + found.problem()));
        catalog.approve(found.id(), found.fingerprint());

        try {
            catalog.test(found.id());
            out.println("Check: passed");

            MetadataProvider provider = catalog.provider(found.id()).orElseThrow();
            String year = System.getProperty("provider.year", "");
            List<SearchResult> results = provider.search(SearchQuery.of(
                    System.getProperty("provider.title"),
                    year.isBlank() ? null : Integer.valueOf(year), null));

            out.println("\n=== Search: " + results.size() + " result(s)");
            results.forEach(r -> out.println("  " + r.id() + "  " + r.title() + "  " + r.year()));
            if (results.isEmpty()) {
                return;
            }

            MovieDetails movie = provider.details(results.getFirst().id());
            out.println("\n=== Details of the first result");
            for (var part : MovieDetails.class.getRecordComponents()) {
                try {
                    out.println("  " + part.getName() + ": " + part.getAccessor().invoke(movie));
                } catch (ReflectiveOperationException e) {
                    throw new IllegalStateException(e);
                }
            }

            byte[] poster = provider.image(movie.poster(), MetadataProvider.ImageKind.POSTER);
            if (poster == null) {
                out.println("\nPoster: none");
            } else {
                Path file = Files.write(output.resolve("poster.jpg"), poster);
                out.println("\nPoster saved to " + file);
            }
        } catch (RuntimeException e) {
            out.println("\nFailed: " + e.getMessage());
        }
    }
}
