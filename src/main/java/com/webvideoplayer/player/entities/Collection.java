package com.webvideoplayer.player.entities;

import com.webvideoplayer.player.enums.CollectionType;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.UuidGenerator;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Entity
@Table(name = "collections")
public class Collection {


    @Id
    @GeneratedValue
    @UuidGenerator
    private String id;

    private String title;

    private String folder;

    private String tagline;

    /** A {@link CollectionType} name. Empty for collections saved before there were kinds. */
    private String type;

    public Collection(String id, String title, String folder, String tagline) {
        this(id, title, folder, tagline, null);
    }

    public String getType() {
        return type == null ? CollectionType.MOVIES.name() : type;
    }

    public CollectionType kind() {
        return CollectionType.of(type);
    }
}
