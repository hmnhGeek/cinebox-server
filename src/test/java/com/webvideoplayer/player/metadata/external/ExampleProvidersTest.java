package com.webvideoplayer.player.metadata.external;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

/** The providers shipped as examples must stay installable. */
class ExampleProvidersTest {

    @Test
    void theirManifestsAreValid() throws Exception {
        for (String name : List.of("template", "wikidata")) {
            Map<?, ?> manifest = new ObjectMapper().readValue(Files.readAllBytes(
                    Path.of("examples", "providers", name, "provider.json")), Map.class);

            assertDoesNotThrow(() -> ProviderManifest.read(manifest));
        }
    }
}
