package com.webvideoplayer.player.metadata;

import com.webvideoplayer.player.tmdb.TmdbClient;
import com.webvideoplayer.player.tmdb.TmdbMetadataProvider;
import com.webvideoplayer.player.tmdb.TmdbMovie;
import com.webvideoplayer.player.services.impl.TmdbSettingsService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;

import javax.xml.parsers.DocumentBuilderFactory;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Pins the layout of a new movie.nfo, element by element. */
class MovieNfoWriterTest {

    @TempDir
    Path folder;

    @Test
    void writesEveryDetailInTheSameOrderAsBefore() throws Exception {
        TmdbMovie movie = new TmdbMovie(
                7, "The Matrix", "Matrix Original", "Welcome.", "A hacker.",
                "1999-03-30", 1999, 136, List.of("Action"), List.of("Warner"),
                "United States of America", "US", "English", "https://example.org",
                "tt0133093", 8.2, 25000, "R", List.of("Director One"),
                List.of("Writer One"), List.of(new TmdbMovie.CastMember("Keanu Reeves", "Neo")),
                List.of("simulation"), "/abcdef123.jpg", "/ghijkl456.jpg");

        TmdbSettingsService settings = mock(TmdbSettingsService.class);
        TmdbClient client = mock(TmdbClient.class);
        when(settings.getApiKey()).thenReturn(java.util.Optional.of("key"));
        when(client.details("key", 7)).thenReturn(movie);

        Path nfo = new MovieNfoWriter().write(
                folder, "tmdb", new TmdbMetadataProvider(settings, client).details("7"));

        assertEquals(List.of(
                "title=The Matrix",
                "originaltitle=Matrix Original",
                "sorttitle=The Matrix",
                "year=1999",
                "premiered=1999-03-30",
                "releasedate=1999-03-30",
                "runtime=136",
                "plot=A hacker.",
                "outline=A hacker.",
                "country=United States of America",
                "originalcountry=US",
                "language=English",
                "website=https://example.org",
                "mpaa=R",
                "uniqueid[default=true][type=tmdb]=7",
                "uniqueid[type=imdb]=tt0133093",
                "rating=8.2",
                "votes=25000",
                "tagline=Welcome.",
                "genre=Action",
                "studio=Warner",
                "director=Director One",
                "writer=Writer One",
                "tag=simulation",
                "actor/name=Keanu Reeves",
                "actor/role=Neo",
                "actor/type=Actor"
        ), elements(nfo));
    }

    private List<String> elements(Path nfo) throws Exception {
        Element root = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(nfo.toFile()).getDocumentElement();
        List<String> found = new ArrayList<>();
        collect(root, "", found);
        return found;
    }

    private void collect(Element parent, String prefix, List<String> found) {
        for (Node node = parent.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (!(node instanceof Element element)) {
                continue;
            }
            if (element.getTagName().equals("actor")) {
                collect(element, "actor/", found);
                continue;
            }
            StringBuilder line = new StringBuilder(prefix).append(element.getTagName());
            NamedNodeMap attributes = element.getAttributes();
            for (int i = 0; i < attributes.getLength(); i++) {
                line.append('[').append(attributes.item(i).getNodeName()).append('=')
                        .append(attributes.item(i).getNodeValue()).append(']');
            }
            found.add(line.append('=').append(element.getTextContent()).toString());
        }
    }
}
