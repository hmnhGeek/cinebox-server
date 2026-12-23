package com.webvideoplayer.player.lan;

import com.webvideoplayer.player.auth.AuthService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Runs the real server on a throwaway database and calls it over this computer's own network
 * address, which the server sees as another device. Skipped when there is no network.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class LanModeTest {

    private static final Path DIR;

    static {
        try {
            DIR = Files.createTempDirectory("cinebox-lan-test");
        } catch (IOException ex) {
            throw new ExceptionInInitializerError(ex);
        }
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("cinebox.database.path", () -> DIR.resolve("test.db").toString());
        r.add("cinebox.database.key-file", () -> DIR.resolve("db.key").toString());
        r.add("cinebox.person-profiles.storage.root", () -> DIR.resolve("profiles").toString());
        r.add("cinebox.person-profiles.storage.key-file", () -> DIR.resolve("img.key").toString());
    }

    @Autowired
    LanMode lan;

    @Autowired
    AuthService auth;

    /** An administrator's session, so these tests are only about which devices get through. */
    private static String session;

    @Value("${local.server.port}")
    int port;

    private final HttpClient http = HttpClient.newHttpClient();
    private String lanUrl;

    @BeforeEach
    void needsANetwork() {
        InetAddress address = LanMode.findAddress();
        assumeTrue(address != null, "no home network on this machine");
        lanUrl = "http://" + address.getHostAddress() + ":" + port;
    }

    @BeforeEach
    void signedIn() {
        if (session == null) {
            session = "CINEBOX_SESSION=" + auth.setUp("admin", "Admin", "a long test password").token();
        }
    }

    @AfterEach
    void off() {
        lan.turnOff();
    }

    @AfterAll
    static void removeLongFile() throws IOException {
        Files.deleteIfExists(DIR.resolve("long.bin"));
    }

    private int localStatus() throws Exception {
        return get("http://127.0.0.1:" + port + "/api/v1/collections", "*/*", null).statusCode();
    }

    private HttpResponse<String> get(String url, String accept, String cookie) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(url)).header("Accept", accept);
        request.header("Cookie", cookie == null ? session : session + "; " + cookie);
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> verify(String body) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create(lanUrl + DeviceVerificationController.PATH))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void startsOnThisComputerOnly() throws Exception {
        assertFalse(lan.status().on());
        assertNull(lan.status().code());
        assertEquals(200, localStatus());
        assertThrows(ConnectException.class, () -> get(lanUrl + "/", "text/html", null));
    }

    @Test
    void anUnverifiedDeviceGetsOnlyTheCodePage() throws Exception {
        lan.turnOn();
        for (String path : new String[]{"/api/v1/collections", "/api/v1/settings", "//api/v1/collections",
                "/api;x=1/v1/collections", "/%61pi/v1/collections", "/v3/api-docs",
                "/api/v1/device/verify", "/api/v1/device/verify/../../collections", "/assets/app.js", "/nothing"}) {
            int status = get(lanUrl + path, "*/*", null).statusCode();
            assertTrue(status == 401 || status == 400, path + " gave " + status);
        }
        var page = get(lanUrl + "/collections/some-id", "text/html", null);
        assertEquals(401, page.statusCode());
        assertTrue(page.body().contains("Verify this device"));
        assertEquals("no-store", page.headers().firstValue("Cache-Control").orElse(null));
        assertEquals(401, verify("{\"code\":\"" + "1".repeat(500) + "\"}").statusCode());
        assertEquals(200, localStatus());
    }

    @Test
    void aDeviceGetsInWithTheCodeUntilLanModeIsTurnedOff() throws Exception {
        assertEquals(lanUrl, lan.turnOn().url());
        String right = lan.status().code().digits();
        String wrong = right.equals("000000") ? "000001" : "000000";
        assertEquals(403, verify("{\"code\":\"" + wrong + "\"}").statusCode());

        var verified = verify("{\"code\":\"" + right + "\"}");
        assertEquals(200, verified.statusCode());
        String setCookie = verified.headers().firstValue("Set-Cookie").orElseThrow();
        assertTrue(setCookie.contains("HttpOnly") && setCookie.contains("SameSite=Lax"), setCookie);
        String cookie = setCookie.substring(0, setCookie.indexOf(';'));

        assertEquals(200, get(lanUrl + "/api/v1/collections", "*/*", cookie).statusCode());
        assertEquals(403, get(lanUrl + "/api/v1/folders", "*/*", cookie).statusCode());
        assertEquals(1, lan.status().devices().size());

        lan.turnOff();
        assertThrows(IOException.class, () -> get(lanUrl + "/api/v1/collections", "*/*", cookie));
        assertEquals(200, localStatus());

        lan.turnOn();
        assertEquals(401, get(lanUrl + "/api/v1/collections", "*/*", cookie).statusCode());
    }

    /** Serves a file the same way as the video endpoint does. */
    @TestConfiguration
    static class LongFile {
        static final long SIZE = 256L * 1024 * 1024;

        @RestController
        static class Controller {
            @GetMapping("/api/test/long-file")
            ResponseEntity<Resource> file() throws IOException {
                Path file = DIR.resolve("long.bin");
                if (!Files.exists(file)) {
                    try (RandomAccessFile made = new RandomAccessFile(file.toFile(), "rw")) {
                        made.setLength(SIZE);
                    }
                }
                return ResponseEntity.ok().contentType(MediaType.APPLICATION_OCTET_STREAM)
                        .body(new FileSystemResource(file));
            }
        }
    }

    private String verifiedCookie() throws Exception {
        String setCookie = verify("{\"code\":\"" + lan.status().code().digits() + "\"}")
                .headers().firstValue("Set-Cookie").orElseThrow();
        return setCookie.substring(0, setCookie.indexOf(';'));
    }

    /** Reads to the end, or until the server cuts it off; gives the number of bytes that arrived. */
    private static long drain(InputStream in) {
        long total = 0;
        byte[] buffer = new byte[64 * 1024];
        try (in) {
            for (int n; (n = in.read(buffer)) > 0; ) {
                total += n;
            }
        } catch (IOException cutOff) {
            // expected for the disconnected device
        }
        return total;
    }

    @Test
    void disconnectingADeviceStopsWhatItIsPlayingAndLeavesTheOthersAlone() throws Exception {
        lan.turnOn();
        String first = verifiedCookie();
        String second = verifiedCookie();
        for (String range : new String[]{null, "bytes=1000-"}) {
            if (range != null) {
                first = verifiedCookie();
            }
            List<InputStream> streams = new ArrayList<>();
            for (String cookie : new String[]{first, second}) {
                HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(lanUrl + "/api/test/long-file"))
                        .header("Cookie", session + "; " + cookie);
                if (range != null) {
                    request.header("Range", range);
                }
                var response = http.send(request.build(), HttpResponse.BodyHandlers.ofInputStream());
                assertEquals(range == null ? 200 : 206, response.statusCode());
                assertTrue(response.body().readNBytes(100_000).length == 100_000);
                streams.add(response.body());
            }
            // The second device was verified before the first one's new visit, so find the first by its position.
            var devices = lan.status().devices();
            lan.disconnect((range == null ? devices.getFirst() : devices.getLast()).id());

            assertTimeoutPreemptively(Duration.ofSeconds(60), () -> {
                assertTrue(drain(streams.get(0)) < LongFile.SIZE / 2, "the movie kept playing");
                assertTrue(drain(streams.get(1)) > LongFile.SIZE - 200_000, "the other device was cut off");
            });
            assertEquals(401, get(lanUrl + "/api/v1/collections", "*/*", first).statusCode());
            assertEquals(200, get(lanUrl + "/api/v1/collections", "*/*", second).statusCode());
        }

        lan.disconnectAll();
        assertTrue(lan.status().on());
        assertEquals(401, get(lanUrl + "/api/v1/collections", "*/*", second).statusCode());
    }

    @Test
    void aPortInUseIsReportedAndCanBeRetried() throws Exception {
        try (ServerSocket taken = new ServerSocket(port, 1, LanMode.findAddress())) {
            assertThrows(IllegalStateException.class, lan::turnOn);
            assertFalse(lan.status().on());
        }
        assertTrue(lan.turnOn().on());
    }
}
