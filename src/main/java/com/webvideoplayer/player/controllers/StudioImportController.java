package com.webvideoplayer.player.controllers;

import com.webvideoplayer.player.dto.StudioImportDTO;
import com.webvideoplayer.player.services.impl.StudioBannerImports;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** Banner folder imports, for the dialog and the Tasks menu. */
@RestController
@RequestMapping("/api/v1/studio-imports")
@RequiredArgsConstructor
public class StudioImportController {

    private final StudioBannerImports imports;

    @GetMapping
    public List<StudioImportDTO> statuses() {
        return imports.statuses();
    }

    @DeleteMapping("/{studioId}")
    public void dismiss(@PathVariable String studioId) {
        imports.dismiss(studioId);
    }
}
