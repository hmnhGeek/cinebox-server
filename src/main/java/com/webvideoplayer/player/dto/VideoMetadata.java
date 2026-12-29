package com.webvideoplayer.player.dto;

import lombok.*;

import java.util.List;

@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class VideoMetadata {
    private String id;
    private String collectionId;

    private String title;
    private String originalTitle;
    private String sortTitle;

    private String plot;
    private String outline;

    private Integer year;
    private String premiered;
    private String releaseDate;
    private Integer runtime;

    private String resolution;
    private Integer width;
    private Integer height;
    private Long durationSeconds;
    private Long fileSizeBytes;

    private StudioDTO studio;
    private List<StudioDTO> studios;

    private List<PersonDTO> directors;
    private List<PersonDTO> writers;

    /* Read-only, from the NFO file. Filled where one film is read, not in lists. */
    private List<com.webvideoplayer.player.metadata.ExtraDetail> extra;
    private List<TagDTO> tags;
    private List<ActorDTO> actors;
    private List<GenreDTO> genres;

    private String country;
    private String originalCountry;
    private String language;
    private String mpaa;
    private String website;

    private String thumbnailUrl;

    /** For a videos collection, the sub-folder the file is in ("2024 / Goa"), empty at the top. */
    private String folder;
}