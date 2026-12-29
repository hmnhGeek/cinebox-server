package com.webvideoplayer.player.metadata;

import com.webvideoplayer.player.metadata.external.ProviderCatalog;
import com.webvideoplayer.player.tmdb.TmdbMetadataProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.Optional;

/** Finds a provider by id: TMDB, which is built in, or an approved external one. */
@Service
@RequiredArgsConstructor
public class ProviderRegistry {

    public static final String BUILT_IN = "tmdb";

    private final TmdbMetadataProvider tmdb;
    private final ProviderCatalog catalog;

    public Optional<MetadataProvider> find(String id) {
        return id == null || id.isBlank() || id.equals(BUILT_IN)
                ? Optional.of(tmdb)
                : catalog.provider(id);
    }
}
