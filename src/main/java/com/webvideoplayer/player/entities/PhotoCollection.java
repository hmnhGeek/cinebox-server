package com.webvideoplayer.player.entities;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.UuidGenerator;

/**
 * A folder of photos on disk, with a name. Its sub-folders are found automatically as albums,
 * so only this record is stored; the photos stay where they are.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Entity
@Table(name = "photo_collections")
public class PhotoCollection {

    @Id
    @GeneratedValue
    @UuidGenerator
    private String id;

    private String name;

    private String folder;
}
