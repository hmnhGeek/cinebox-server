
package com.webvideoplayer.player.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.nio.file.Path;

@Getter
@Setter
@ConfigurationProperties(prefix = "cinebox.person-profiles.storage")
public class PersonProfileStorageProperties {

    /**
     * Root directory for person profile images.
     * This directory must already exist and be accessible.
     */
    private Path root = Path.of("./data/person-profiles");

    /**
     * Relative marker path that confirms the expected storage is available.
     * Create this file manually in the configured storage root.
     */
    private String markerFileName = ".cinebox-profile-storage";

    /**
     * Location of the image encryption key file. Must be outside the storage
     * root. Defaults to ~/.cinebox/profile-images.key. The environment
     * variable CINEBOX_PROFILE_KEY (Base64, 32 bytes) overrides the file.
     */
    private Path keyFile;
}
