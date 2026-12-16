package com.webvideoplayer.player.controllers;

import com.webvideoplayer.player.dto.DashboardDTO;
import com.webvideoplayer.player.dto.StatisticsDTO;
import com.webvideoplayer.player.dto.SyncAllStatusDTO;
import com.webvideoplayer.player.services.impl.DashboardService;
import com.webvideoplayer.player.services.impl.StatisticsService;
import com.webvideoplayer.player.services.impl.SyncAllService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;

import java.util.List;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/dashboard")
@RequiredArgsConstructor
public class DashboardController {

    private final DashboardService dashboardService;
    private final SyncAllService syncAllService;
    private final StatisticsService statisticsService;

    /** Read-only statistics about the available library. */
    @GetMapping("/statistics")
    public StatisticsDTO getStatistics(
            @RequestParam(name = "collectionId", required = false) List<String> collectionIds
    ) {
        return statisticsService.getStatistics(collectionIds);
    }

    /** Progress of the running or last "sync all" job. */
    @GetMapping("/sync-all")
    public SyncAllStatusDTO getSyncAllStatus() {
        return syncAllService.status();
    }

    /** Starts syncing every available collection, or joins the running job. */
    @PostMapping("/sync-all")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public SyncAllStatusDTO startSyncAll() {
        return syncAllService.start();
    }

    @GetMapping
    public DashboardDTO getDashboard() {
        return dashboardService.getDashboard();
    }
}
