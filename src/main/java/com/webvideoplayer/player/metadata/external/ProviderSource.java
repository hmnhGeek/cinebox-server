package com.webvideoplayer.player.metadata.external;

import java.io.IOException;
import java.nio.file.Path;
import java.util.function.Function;

/** Where an installed provider's program is: a folder, or an encrypted package. */
interface ProviderSource {

    /** Changes whenever anything in the program does. */
    String fingerprint() throws IOException;

    /**
     * Runs {@code use} with a folder holding the program, but only if it is still the
     * one with the approved fingerprint.
     */
    <T> T withFiles(String approved, Function<Path, T> use) throws IOException;

    static ProviderSource folder(Path folder) {
        return new ProviderSource() {
            @Override
            public String fingerprint() throws IOException {
                return ProviderFiles.fingerprint(folder);
            }

            @Override
            public <T> T withFiles(String approved, Function<Path, T> use) throws IOException {
                if (!fingerprint().equals(approved)) {
                    throw new IOException("The provider has changed");
                }
                return use.apply(folder);
            }
        };
    }
}
