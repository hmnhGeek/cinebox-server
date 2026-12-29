package com.webvideoplayer.player.metadata.external;

import com.webvideoplayer.player.metadata.MetadataProviderException;
import com.webvideoplayer.player.metadata.MetadataProviderException.Code;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Runs a provider once: writes the request to it, reads its answer, and stops it,
 * with everything it started, if it takes too long or says too much. No shell is
 * involved. A provider is written once for every operating system, so program
 * names are given without ".exe" and either Python name finds Python.
 */
@Component
public class ProcessRunner {

    static final int MOST_OUTPUT = 2 * 1024 * 1024;
    private static final int MOST_LOG = 64 * 1024;

    /* The only parts of CineBox's own environment a provider sees. */
    private static final List<String> INHERITED = List.of(
            "PATH", "HOME", "LANG", "LC_ALL", "TMPDIR",
            "PATHEXT", "SystemRoot", "SystemDrive", "windir", "TEMP", "TMP");

    public record Result(byte[] output, String log) {
    }

    public Result run(
            List<String> command,
            Path folder,
            Path dataFolder,
            byte[] request,
            Duration timeout
    ) {
        List<String> resolved = new ArrayList<>(command);
        resolved.set(0, program(command.getFirst(), folder));

        ProcessBuilder builder = new ProcessBuilder(resolved).directory(folder.toFile());
        Map<String, String> environment = builder.environment();
        environment.clear();
        for (String name : INHERITED) {
            String value = System.getenv(name);
            if (value != null) {
                environment.put(name, value);
            }
        }
        environment.put("PYTHONUTF8", "1");
        environment.put("PYTHONDONTWRITEBYTECODE", "1");
        environment.put("CINEBOX_PROVIDER_DATA_DIR", dataFolder.toAbsolutePath().toString());

        Process process;
        try {
            Files.createDirectories(dataFolder);
            process = builder.start();
        } catch (IOException e) {
            throw new MetadataProviderException(Code.CRASHED, "could not be started");
        }

        Capture output = new Capture(process.getInputStream(), MOST_OUTPUT, false);
        Capture log = new Capture(process.getErrorStream(), MOST_LOG, true);
        Thread input = Thread.ofVirtual().start(() -> {
            try (OutputStream stdin = process.getOutputStream()) {
                stdin.write(request);
            } catch (IOException ignored) {
                // It ended without reading; its exit code and output tell the story.
            }
        });

        try {
            long deadline = System.nanoTime() + timeout.toNanos();

            while (!process.waitFor(50, TimeUnit.MILLISECONDS)) {
                if (output.overflowed) {
                    throw new MetadataProviderException(Code.BAD_RESPONSE, "sent too much");
                }
                if (System.nanoTime() > deadline) {
                    throw new MetadataProviderException(Code.TIMEOUT, "took too long");
                }
            }

            // Something it started may still hold the pipe open.
            if (!output.finish(Duration.ofSeconds(5))) {
                throw new MetadataProviderException(Code.TIMEOUT, "took too long");
            }
            log.finish(Duration.ofSeconds(1));
            input.join(Duration.ofSeconds(1));

            if (output.overflowed) {
                throw new MetadataProviderException(Code.BAD_RESPONSE, "sent too much");
            }
            if (process.exitValue() != 0) {
                throw new CrashedException(process.exitValue(), log.text());
            }

            return new Result(output.bytes(), log.text());

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new MetadataProviderException(Code.UNAVAILABLE, "was interrupted");
        } finally {
            stop(process);
        }
    }

    /** A crash keeps the provider's own log, for the administrator. */
    static class CrashedException extends MetadataProviderException {
        final String log;

        CrashedException(int exitCode, String log) {
            super(Code.CRASHED, "stopped with an error (exit code " + exitCode + ")");
            this.log = log;
        }
    }

    /* A file in the provider's folder comes first, then PATH. Batch files are not run. */
    private String program(String name, Path folder) {
        boolean windows = java.io.File.separatorChar == '\\';

        // Windows calls it "python"; elsewhere that may be missing, or an old version.
        List<String> names = name.equals("python") || name.equals("python3")
                ? windows ? List.of("python", "python3") : List.of("python3", "python")
                : List.of(name);

        for (String each : names) {
            Path found = find(each, folder, windows);
            if (found != null) {
                return found.toAbsolutePath().toString();
            }
        }

        throw new MetadataProviderException(Code.NOT_INSTALLED,
                "needs \"" + Path.of(name).getFileName() + "\", which was not found on this computer");
    }

    private Path find(String name, Path folder, boolean windows) {
        List<Path> candidates = new ArrayList<>();
        Path given = Path.of(name);

        if (given.isAbsolute()) {
            candidates.add(given);
        } else {
            candidates.add(folder.resolve(given));
            String path = System.getenv("PATH");
            if (path != null && given.getNameCount() == 1) {
                for (String entry : path.split(java.io.File.pathSeparator)) {
                    if (!entry.isBlank()) {
                        candidates.add(Path.of(entry.replace("\"", "")).resolve(given));
                    }
                }
            }
        }

        for (Path candidate : candidates) {
            Path file = windows && !name.toLowerCase(java.util.Locale.ROOT).endsWith(".exe")
                    ? candidate.resolveSibling(candidate.getFileName() + ".exe")
                    : candidate;

            if (Files.isRegularFile(file) && (windows || Files.isExecutable(file))) {
                return file;
            }
        }

        return null;
    }

    private void stop(Process process) {
        process.descendants().forEach(ProcessHandle::destroyForcibly);
        process.destroyForcibly();
        try {
            // Windows keeps its files locked until it has gone.
            process.waitFor(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /* Drains a stream on its own thread, so a full pipe never stalls the provider. */
    private static class Capture {
        private final ByteArrayOutputStream kept = new ByteArrayOutputStream();
        private final Thread thread;
        volatile boolean overflowed;

        Capture(InputStream stream, int limit, boolean keepGoing) {
            thread = Thread.ofVirtual().start(() -> {
                byte[] buffer = new byte[8192];
                try (stream) {
                    for (int read = stream.read(buffer); read >= 0; read = stream.read(buffer)) {
                        synchronized (kept) {
                            int room = limit - kept.size();
                            kept.write(buffer, 0, Math.min(read, Math.max(room, 0)));
                            if (read > room && !keepGoing) {
                                overflowed = true;
                            }
                        }
                    }
                } catch (IOException ignored) {
                    // The process was stopped.
                }
            });
        }

        boolean finish(Duration wait) throws InterruptedException {
            return thread.join(wait);
        }

        byte[] bytes() {
            synchronized (kept) {
                return kept.toByteArray();
            }
        }

        String text() {
            return new String(bytes(), StandardCharsets.UTF_8);
        }
    }
}
