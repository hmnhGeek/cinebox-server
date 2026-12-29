package com.webvideoplayer.player.metadata;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.util.ArrayList;
import java.util.List;

/** A detail a provider knows that has no field of its own, such as a season. */
@Embeddable
public record ExtraDetail(
        @Column(length = 40) String label,
        @Column(name = "detail_value", length = 500) String value
) {

    /**
     * The details in an NFO file's root element. A file written by hand is not held
     * to the limits, so what it says is cut to fit.
     */
    public static List<ExtraDetail> read(Element root) {
        List<ExtraDetail> found = new ArrayList<>();

        for (Node node = root.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node instanceof Element element
                    && element.getTagName().equalsIgnoreCase("cineboxextra")
                    && found.size() < 20) {
                String label = cut(element.getAttribute("label"), 40);
                String value = cut(element.getAttribute("value"), 500);

                if (!label.isEmpty() && !value.isEmpty()) {
                    found.add(new ExtraDetail(label, value));
                }
            }
        }

        return found;
    }

    private static String cut(String text, int max) {
        String trimmed = text.trim();
        return trimmed.substring(0, Math.min(trimmed.length(), max));
    }
}
