package com.webvideoplayer.player.controllers;

import com.webvideoplayer.player.metadata.external.ProviderCatalog;
import com.webvideoplayer.player.metadata.external.ProviderManifest;
import com.webvideoplayer.player.tmdb.TmdbMetadataProvider;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MetadataProviderControllerTest {

    private final ProviderCatalog catalog = mock(ProviderCatalog.class);
    private final TmdbMetadataProvider tmdb = mock(TmdbMetadataProvider.class);
    private final MetadataProviderController controller = new MetadataProviderController(catalog, tmdb);

    @Test
    void approvesOnlyOnTheComputerCineBoxRunsOn() {
        MockHttpServletRequest elsewhere = new MockHttpServletRequest();
        elsewhere.setRemoteAddr("192.168.1.20");

        var error = assertThrows(ResponseStatusException.class, () -> controller.approve("sample",
                new MetadataProviderController.ApproveRequest("abc"), elsewhere));

        assertEquals(403, error.getStatusCode().value());
        verify(catalog, never()).approve(any(), any());
    }

    @Test
    void neverSendsBackASecretNorTheCommandToAnotherComputer() {
        ProviderManifest manifest = new ProviderManifest("sample", "Sample", "1",
                List.of("python", "main.py"), Set.of("title"), Set.of("title"),
                List.of(new ProviderManifest.Setting("apiKey", "API key", "secret", true,
                        null, null, List.of())), 0);
        when(catalog.installed()).thenReturn(List.of(new ProviderCatalog.Installed(
                "sample", ProviderCatalog.Status.READY, null, manifest, "abc", false)));
        when(catalog.savedSettings(manifest)).thenReturn(Map.of("apiKey", "s3cret"));
        when(tmdb.notReadyReason()).thenReturn(Optional.empty());

        MockHttpServletRequest elsewhere = new MockHttpServletRequest();
        elsewhere.setRemoteAddr("192.168.1.20");

        var listed = controller.list(elsewhere);
        var setting = listed.providers().get(1).settings().getFirst();

        assertNull(setting.value());
        assertTrue(setting.saved());
        assertNull(listed.folder());
        assertTrue(listed.providers().get(1).command().isEmpty());
    }
}
