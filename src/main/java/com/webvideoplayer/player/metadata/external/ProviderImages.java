package com.webvideoplayer.player.metadata.external;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/**
 * Downloads the pictures a provider points at. The addresses come from outside, so
 * only HTTPS on the public internet is followed, and only a JPEG or PNG is kept.
 */
@Slf4j
@Component
public class ProviderImages {

    private static final int MOST_BYTES = 15 * 1024 * 1024;
    private static final int MOST_REDIRECTS = 3;

    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    /** The bytes, or null when the address is not allowed or holds no usable picture. */
    public byte[] download(String address) {
        if (address == null) {
            return null;
        }

        try {
            URI uri = URI.create(address);

            for (int hop = 0; hop <= MOST_REDIRECTS; hop++) {
                if (!allowed(uri)) {
                    return null;
                }

                HttpResponse<InputStream> response = client.send(
                        HttpRequest.newBuilder(uri)
                                // Some picture hosts refuse a request that names no program.
                                .header("User-Agent", "CineBox")
                                .timeout(Duration.ofSeconds(30))
                                .build(),
                        HttpResponse.BodyHandlers.ofInputStream());

                try (InputStream body = response.body()) {
                    int status = response.statusCode();

                    if (status >= 300 && status < 400) {
                        var next = response.headers().firstValue("location");
                        if (next.isEmpty()) {
                            return null;
                        }
                        uri = uri.resolve(next.get());
                        continue;
                    }

                    if (status != 200) {
                        return null;
                    }

                    byte[] bytes = body.readNBytes(MOST_BYTES + 1);
                    return bytes.length <= MOST_BYTES && picture(bytes) ? bytes : null;
                }
            }
        } catch (IOException | IllegalArgumentException e) {
            log.warn("A provider picture could not be downloaded: {}",
                    e.getClass().getSimpleName());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }

        return null;
    }

    static boolean allowed(URI uri) throws IOException {
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null
                || uri.getUserInfo() != null) {
            return false;
        }

        for (InetAddress address : InetAddress.getAllByName(uri.getHost())) {
            if (!isPublic(address)) {
                return false;
            }
        }

        return true;
    }

    static boolean isPublic(InetAddress address) {
        if (address.isLoopbackAddress() || address.isAnyLocalAddress()
                || address.isLinkLocalAddress() || address.isSiteLocalAddress()
                || address.isMulticastAddress()) {
            return false;
        }

        byte[] b = address.getAddress();
        int first = b[0] & 0xFF;

        if (address instanceof Inet4Address) {
            // "This network", and the range shared by providers and VPNs.
            return first != 0 && !(first == 100 && (b[1] & 0xC0) == 64);
        }

        return (first & 0xFE) != 0xFC; // IPv6 unique local
    }

    private static boolean picture(byte[] bytes) {
        if (bytes.length < 100) {
            return false;
        }
        boolean jpeg = (bytes[0] & 0xFF) == 0xFF && (bytes[1] & 0xFF) == 0xD8;
        boolean png = (bytes[0] & 0xFF) == 0x89 && bytes[1] == 0x50;
        return jpeg || png;
    }
}
