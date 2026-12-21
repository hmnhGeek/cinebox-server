package com.webvideoplayer.player.controllers;

import com.webvideoplayer.player.services.impl.PersonMergeService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/people")
@RequiredArgsConstructor
public class PersonMergeController {

    private final PersonMergeService merges;

    /** The actors to fold into this one. {@code displayName} is optional. */
    public record MergeRequest(List<String> duplicateIds, String displayName) {
    }

    /** What merging these actors would move; nothing changes. */
    @GetMapping("/merge-preview")
    public List<PersonMergeService.Preview> preview(@RequestParam("ids") List<String> ids) {
        return merges.preview(ids);
    }

    @PostMapping("/{personId}/merge")
    public PersonMergeService.Result merge(
            @PathVariable String personId,
            @RequestBody MergeRequest request) {
        return merges.merge(personId, request.duplicateIds(), request.displayName());
    }
}
