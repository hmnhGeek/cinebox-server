package com.webvideoplayer.player.metadata.external;

import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.URI;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProviderImagesTest {

    @Test
    void onlyThePublicInternetIsReached() throws Exception {
        for (String inside : new String[]{"127.0.0.1", "10.0.0.1", "192.168.1.1", "172.16.0.1",
                "169.254.1.1", "0.0.0.0", "100.64.0.1", "224.0.0.1", "::1", "fd00::1",
                "fe80::1", "::ffff:127.0.0.1"}) {
            assertFalse(ProviderImages.isPublic(InetAddress.getByName(inside)), inside);
        }
        assertTrue(ProviderImages.isPublic(InetAddress.getByName("93.184.216.34")));
        assertTrue(ProviderImages.isPublic(InetAddress.getByName("2606:4700::1111")));
    }

    @Test
    void refusesOtherSchemesAndHiddenCredentials() throws Exception {
        assertFalse(ProviderImages.allowed(URI.create("http://93.184.216.34/p.jpg")));
        assertFalse(ProviderImages.allowed(URI.create("file:///C:/p.jpg")));
        assertFalse(ProviderImages.allowed(URI.create("https://user@93.184.216.34/p.jpg")));
        assertFalse(ProviderImages.allowed(URI.create("https://127.0.0.1:8080/p.jpg")));
        assertTrue(ProviderImages.allowed(URI.create("https://93.184.216.34/p.jpg")));
    }
}
