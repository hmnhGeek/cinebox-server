package com.webvideoplayer.player.metadata;

import com.webvideoplayer.player.services.impl.NfoFileService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ExtraDetailTest {

    @TempDir
    Path folder;

    @Test
    void readsDetailsFromAnNfoAndCutsOversizedOnes() throws IOException {
        Files.writeString(folder.resolve("movie.nfo"), """
                <movie>
                  <title>A Film</title>
                  <cineboxextra label="Season" value="Summer 2001"/>
                  <cineboxextra label="%s" value="%s"/>
                  <cineboxextra label="" value="no label"/>
                </movie>
                """.formatted("L".repeat(60), "v".repeat(600)));

        List<ExtraDetail> extra = new NfoFileService().readNfo(folder).extra;

        assertEquals(2, extra.size());
        assertEquals(new ExtraDetail("Season", "Summer 2001"), extra.getFirst());
        assertEquals(40, extra.get(1).label().length());
        assertEquals(500, extra.get(1).value().length());
    }
}
