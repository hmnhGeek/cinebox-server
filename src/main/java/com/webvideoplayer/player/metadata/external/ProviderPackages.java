package com.webvideoplayer.player.metadata.external;

import com.webvideoplayer.player.entities.ApplicationSetting;
import com.webvideoplayer.player.repositories.ApplicationSettingRepository;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Uploaded providers, kept encrypted (AES-256-GCM) as one file each, "id.cbp". The key
 * is kept in CineBox's database, so it goes where the database and its backups go.
 * Nothing here deletes or overwrites a package: an older one is renamed aside.
 */
final class ProviderPackages {

    static final String EXTENSION = ".cbp";
    private static final String KEY_SETTING = "providers.packageKey";
    private static final byte[] MAGIC = "CBP1".getBytes(StandardCharsets.US_ASCII);
    private static final int NONCE_BYTES = 12;

    private final ApplicationSettingRepository settings;
    private final Path root;
    private final RunFolders runs;
    private final SecureRandom random = new SecureRandom();

    ProviderPackages(ApplicationSettingRepository settings, Path root, RunFolders runs) {
        this.settings = settings;
        this.root = root;
        this.runs = runs;
    }

    Path file(String id) {
        return root.resolve(id + EXTENSION);
    }

    /** The .zip as it was uploaded. Fails when the file was altered or belongs to another id. */
    byte[] open(String id) throws IOException {
        byte[] sealed = Files.readAllBytes(file(id));

        if (sealed.length < MAGIC.length + NONCE_BYTES + 17
                || !Arrays.equals(Arrays.copyOf(sealed, MAGIC.length), MAGIC)) {
            throw new IOException("Not a provider package");
        }

        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key(false),
                    new GCMParameterSpec(128, sealed, MAGIC.length, NONCE_BYTES));
            cipher.updateAAD(id.getBytes(StandardCharsets.UTF_8));
            int offset = MAGIC.length + NONCE_BYTES;
            return cipher.doFinal(sealed, offset, sealed.length - offset);
        } catch (GeneralSecurityException e) {
            throw new IOException("This package can't be read. Upload it again.", e);
        }
    }

    void store(String id, byte[] zip) throws IOException {
        byte[] nonce = new byte[NONCE_BYTES];
        random.nextBytes(nonce);
        byte[] sealed;

        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key(true), new GCMParameterSpec(128, nonce));
            cipher.updateAAD(id.getBytes(StandardCharsets.UTF_8));
            sealed = cipher.doFinal(zip);
        } catch (GeneralSecurityException e) {
            throw new IOException("Encryption failed", e);
        }

        Files.createDirectories(root);
        Path temp = Files.createTempFile(root, ".upload-", ".tmp");
        Files.write(temp, ByteBuffer.allocate(MAGIC.length + NONCE_BYTES + sealed.length)
                .put(MAGIC).put(nonce).put(sealed).array());

        if (Files.exists(file(id), LinkOption.NOFOLLOW_LINKS)) {
            String when = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS"));
            // No ATOMIC_MOVE, which would replace an existing file.
            Files.move(file(id), root.resolve(id + ".previous-" + when + EXTENSION));
        }
        Files.move(temp, file(id), StandardCopyOption.ATOMIC_MOVE);
    }

    /** Deletes a provider's package and the older ones kept beside it. */
    void delete(String id) throws IOException {
        Pattern mine = Pattern.compile(Pattern.quote(id)
                + "(\\.previous-\\d{8}-\\d{6}-\\d{3})?" + Pattern.quote(EXTENSION));
        List<Path> packages;

        try (Stream<Path> files = Files.list(root)) {
            packages = files
                    .filter(f -> mine.matcher(f.getFileName().toString()).matches())
                    .filter(f -> Files.isRegularFile(f, LinkOption.NOFOLLOW_LINKS))
                    .toList();
        }
        for (Path file : packages) {
            Files.delete(file);
        }
    }

    ProviderSource source(String id) {
        return new ProviderSource() {
            @Override
            public String fingerprint() throws IOException {
                return ProviderZip.fingerprint(open(id));
            }

            @Override
            public <T> T withFiles(String approved, Function<Path, T> use) throws IOException {
                // The bytes that are checked are the bytes that are run.
                byte[] zip = open(id);
                if (!ProviderZip.fingerprint(zip).equals(approved)) {
                    throw new IOException("The provider has changed");
                }
                Map<String, byte[]> files = ProviderZip.read(zip);
                Path folder = runs.create(files);
                try {
                    makeRunnable(folder, files);
                    return use.apply(folder);
                } finally {
                    runs.remove(folder);
                }
            }
        };
    }

    /* A .zip forgets which files may be run, which matters on Linux and macOS. */
    private void makeRunnable(Path folder, Map<String, byte[]> files) {
        files.keySet().forEach(name -> folder.resolve(name).toFile().setExecutable(true, true));
    }

    private synchronized SecretKeySpec key(boolean create) throws IOException {
        String saved = settings.findById(KEY_SETTING).map(ApplicationSetting::getValue).orElse(null);

        if (saved == null) {
            if (!create) {
                throw new IOException("The key for uploaded providers is missing. Upload it again.");
            }
            byte[] raw = new byte[32];
            random.nextBytes(raw);
            saved = Base64.getEncoder().encodeToString(raw);
            ApplicationSetting setting = new ApplicationSetting(KEY_SETTING, saved);
            setting.setUpdatedAt(LocalDateTime.now().toString());
            settings.save(setting);
        }

        return new SecretKeySpec(Base64.getDecoder().decode(saved), "AES");
    }
}
