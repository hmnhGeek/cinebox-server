package com.webvideoplayer.player.metadata;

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
public class MovieNfoWriter {

    public static final String FILE_NAME = "movie.nfo";

    public Path write(Path movieFolder, String providerId, MovieDetails movie)
            throws IOException {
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
            add(document, root, "sorttitle", movie.sortTitle());
            add(document, root, "year",
                    movie.year() == null ? null : movie.year().toString());
            add(document, root, "premiered", movie.premiered());
            add(document, root, "releasedate", movie.releaseDate());
            add(document, root, "runtime",
                    movie.runtimeMinutes() == null
                            ? null
                            : movie.runtimeMinutes().toString());
            add(document, root, "plot", movie.plot());
            add(document, root, "outline", movie.outline());
            add(document, root, "country", movie.country());
            add(document, root, "originalcountry", movie.originalCountry());
            add(document, root, "language", movie.language());
            add(document, root, "website", movie.website());
            add(document, root, "mpaa", movie.mpaa());

            Element ownId = add(document, root, "uniqueid", movie.id());

            if (ownId != null) {
                ownId.setAttribute("type", providerId);
                ownId.setAttribute("default", "true");
            }

            movie.externalIds().forEach((type, value) -> {
                Element other = type.equals(providerId)
                        ? null
                        : add(document, root, "uniqueid", value);

                if (other != null) {
                    other.setAttribute("type", type);
                }
            });

            add(document, root, "rating",
                    movie.rating() == null ? null : movie.rating().toString());
            add(document, root, "votes",
                    movie.votes() == null ? null : movie.votes().toString());
            add(document, root, "tagline", movie.tagline());

            movie.genres().forEach(v -> add(document, root, "genre", v));
            movie.studios().forEach(v -> add(document, root, "studio", v));
            movie.directors().forEach(v -> add(document, root, "director", v));
            movie.writers().forEach(v -> add(document, root, "writer", v));
            movie.tags().forEach(v -> add(document, root, "tag", v));

            for (MovieDetails.Actor member : movie.actors()) {
                Element actor = document.createElement("actor");
                add(document, actor, "name", member.name());
                add(document, actor, "role", member.role());
                add(document, actor, "type", "Actor");
                root.appendChild(actor);
            }

            // Attributes only, so that a library scan cannot read them as other fields.
            for (ExtraDetail detail : movie.extra()) {
                Element extra = document.createElement("cineboxextra");
                extra.setAttribute("label", detail.label());
                extra.setAttribute("value", detail.value());
                root.appendChild(extra);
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
