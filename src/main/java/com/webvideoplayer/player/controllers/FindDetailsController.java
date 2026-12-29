package com.webvideoplayer.player.controllers;

import com.webvideoplayer.player.dto.FindDetailsDtos.Applied;
import com.webvideoplayer.player.dto.FindDetailsDtos.ApplyRequest;
import com.webvideoplayer.player.dto.FindDetailsDtos.Matches;
import com.webvideoplayer.player.dto.FindDetailsDtos.Preview;
import com.webvideoplayer.player.dto.FindDetailsDtos.PreviewRequest;
import com.webvideoplayer.player.services.impl.FindDetailsService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** "Find details" for a film already in the library. Administrators only. */
@RestController
@RequestMapping("/api/v1/media-items/{mediaItemId}/find-details")
@RequiredArgsConstructor
public class FindDetailsController {

    private final FindDetailsService findDetails;

    public record SearchRequest(String providerId, String title, Integer year,
                                AddMovieController.Filters filters) {
    }

    @PostMapping("/search")
    public Matches search(@PathVariable String mediaItemId, @RequestBody SearchRequest request) {
        return findDetails.search(mediaItemId, request.providerId(),
                AddMovieController.query(request.filters()),
                request.title(), request.year());
    }

    @PostMapping("/preview")
    public Preview preview(@PathVariable String mediaItemId, @RequestBody PreviewRequest request) {
        return findDetails.preview(mediaItemId, request.token(), request.candidateId());
    }

    @GetMapping("/picture")
    public ResponseEntity<byte[]> picture(@PathVariable String mediaItemId,
                                          @RequestParam String token,
                                          @RequestParam(required = false) String id,
                                          @RequestParam(required = false) String kind,
                                          @RequestParam(defaultValue = "false") boolean current) {
        byte[] bytes = findDetails.picture(mediaItemId, token, id, kind, current);

        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .contentType((bytes[0] & 0xFF) == 0x89 ? MediaType.IMAGE_PNG : MediaType.IMAGE_JPEG)
                .body(bytes);
    }

    @PostMapping("/apply")
    public Applied apply(@PathVariable String mediaItemId, @RequestBody ApplyRequest request) {
        return findDetails.apply(mediaItemId, request);
    }
}
