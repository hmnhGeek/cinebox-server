package com.webvideoplayer.player.controllers;

import com.webvideoplayer.player.lan.DeviceAccess;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** What Settings shows about this copy of CineBox. Read only: LAN mode is changed from the tray. */
@RestController
@RequestMapping("/api/v1/about")
public class AboutController {

    public record About(String version, boolean lanOn) {
    }

    private final DeviceAccess access;
    private final String version;

    public AboutController(DeviceAccess access, @Value("${cinebox.version:0.0.0}") String version) {
        this.access = access;
        this.version = version;
    }

    @GetMapping
    public About about() {
        return new About(version, access.isOpen());
    }
}
