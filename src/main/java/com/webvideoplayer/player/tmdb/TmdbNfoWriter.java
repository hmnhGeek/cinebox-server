package com.webvideoplayer.player.tmdb;

import com.webvideoplayer.player.tmdb.TmdbMovie.CastMember;
import org.springframework.stereotype.Component;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerException;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * Writes a new movie.nfo in the same layout as the NFO files CineBox
 * already reads. Never overwrites an existing file.
 */
@Component
public class TmdbNfoWriter {

    public static final String FILE_NAME = "movie.nfo";

    public Path write(Path movieFolder, TmdbMovie movie) throws IOException {
        Path nfo = movieFolder.resolve(FILE_NAME);

        if (Files.exists(nfo)) {
            throw new IOException("An NFO file already exists: " + nfo);
        }

        Path temp = movieFolder.resolve(FILE_NAME + ".part");

        try {
            Document document = DocumentBuilderFactory.newInstance()
                    .newDocumentBuilder()
                    .newDocument();

            Element root = document.createElement("movie");
            document.appendChild(root);

            add(document, root, "title", movie.title());
            add(document, root, "originaltitle", movie.originalTitle());
            add(document, root, "sorttitle", movie.title());
            add(document, root, "year",
                    movie.year() == null ? null : movie.year().toString());
            add(document, root, "premiered", movie.releaseDate());
            add(document, root, "releasedate", movie.releaseDate());
            add(document, root, "runtime",
                    movie.runtimeMinutes() == null
                            ? null
                            : movie.runtimeMinutes().toString());
            add(document, root, "plot", movie.overview());
            add(document, root, "outline", movie.overview());
            add(document, root, "country", movie.countryName());
            add(document, root, "originalcountry", movie.countryCode());
            add(document, root, "language", movie.language());
            add(document, root, "website", movie.homepage());
            add(document, root, "mpaa", movie.certification());

            Element tmdbId = add(
                    document, root, "uniqueid", Long.toString(movie.id())
            );
            tmdbId.setAttribute("type", "tmdb");
            tmdbId.setAttribute("default", "true");

            Element imdbId =
                    add(document, root, "uniqueid", movie.imdbId());

            if (imdbId != null) {
                imdbId.setAttribute("type", "imdb");
            }

            add(document, root, "rating",
                    movie.rating() == null ? null : movie.rating().toString());
            add(document, root, "votes",
                    movie.votes() == null ? null : movie.votes().toString());
            add(document, root, "tagline", movie.tagline());

            movie.genres().forEach(v -> add(document, root, "genre", v));
            movie.studios().forEach(v -> add(document, root, "studio", v));
            movie.directors().forEach(v -> add(document, root, "director", v));
            movie.writers().forEach(v -> add(document, root, "writer", v));
            movie.keywords().forEach(v -> add(document, root, "tag", v));

            for (CastMember member : movie.cast()) {
                Element actor = document.createElement("actor");
                add(document, actor, "name", member.name());
                add(document, actor, "role", member.role());
                add(document, actor, "type", "Actor");
                root.appendChild(actor);
            }

            Transformer transformer =
                    TransformerFactory.newInstance().newTransformer();
            transformer.setOutputProperty(OutputKeys.INDENT, "yes");
            transformer.setOutputProperty(OutputKeys.ENCODING, "UTF-8");
            transformer.setOutputProperty(
                    "{http://xml.apache.org/xslt}indent-amount", "4"
            );

            try (var out = Files.newOutputStream(temp)) {
                transformer.transform(
                        new DOMSource(document),
                        new StreamResult(out)
                );
            }

            Files.move(temp, nfo, StandardCopyOption.ATOMIC_MOVE);

            return nfo;

        } catch (ParserConfigurationException | TransformerException e) {
            throw new IOException("Could not write the NFO file", e);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private Element add(
            Document document,
            Element parent,
            String name,
            String value
    ) {
        if (value == null || value.isBlank()) {
            return null;
        }

        Element element = document.createElement(name);
        element.setTextContent(value.trim());
        parent.appendChild(element);

        return element;
    }
}
