package com.webvideoplayer.player.photos;

import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.awt.Graphics2D;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Phone and camera photos are often stored sideways with a note (the EXIF orientation) saying how
 * to turn them. Java's image reader ignores that note, so it is read here and applied by hand.
 * Values follow the EXIF standard: 1 is upright, 2 to 8 are the mirrored and turned cases.
 */
final class ExifOrientation {

    private ExifOrientation() {
    }

    /** The orientation of a JPEG, or 1 when there is none or the file cannot be read. */
    static int read(Path file) {
        String name = file.getFileName().toString().toLowerCase();
        if (!name.endsWith(".jpg") && !name.endsWith(".jpeg")) {
            return 1;
        }
        try (InputStream in = new BufferedInputStream(Files.newInputStream(file), 1 << 16)) {
            if (in.read() != 0xFF || in.read() != 0xD8) {
                return 1;
            }
            for (int guard = 0; guard < 64; guard++) {
                int b;
                do {
                    b = in.read();
                } while (b != 0xFF && b != -1);
                if (b == -1) {
                    return 1;
                }
                int marker;
                do {
                    marker = in.read();
                } while (marker == 0xFF);
                if (marker == -1 || marker == 0xD9 || marker == 0xDA) {
                    return 1;
                }
                int length = (in.read() << 8) | in.read();
                if (length < 2) {
                    return 1;
                }
                if (marker == 0xE1) {
                    byte[] segment = in.readNBytes(length - 2);
                    return fromExifSegment(segment);
                }
                in.skipNBytes(length - 2);
            }
        } catch (IOException | RuntimeException ex) {
            return 1;
        }
        return 1;
    }

    private static int fromExifSegment(byte[] s) {
        if (s.length < 14 || s[0] != 'E' || s[1] != 'x' || s[2] != 'i' || s[3] != 'f'
                || s[4] != 0 || s[5] != 0) {
            return 1;
        }
        int tiff = 6;
        boolean little = s[tiff] == 'I' && s[tiff + 1] == 'I';
        if (!little && !(s[tiff] == 'M' && s[tiff + 1] == 'M')) {
            return 1;
        }
        long ifd = u32(s, tiff + 4, little);
        int at = (int) (tiff + ifd);
        if (ifd < 8 || at < 0 || at + 2 > s.length) {
            return 1;
        }
        int entries = u16(s, at, little);
        for (int i = 0; i < entries; i++) {
            int entry = at + 2 + i * 12;
            if (entry + 12 > s.length) {
                return 1;
            }
            if (u16(s, entry, little) == 0x0112) {
                int value = u16(s, entry + 8, little);
                return value >= 1 && value <= 8 ? value : 1;
            }
        }
        return 1;
    }

    private static int u16(byte[] b, int at, boolean little) {
        return little ? (b[at] & 0xFF) | ((b[at + 1] & 0xFF) << 8)
                : ((b[at] & 0xFF) << 8) | (b[at + 1] & 0xFF);
    }

    private static long u32(byte[] b, int at, boolean little) {
        return little
                ? (u16(b, at, true) & 0xFFFFL) | ((long) u16(b, at + 2, true) << 16)
                : ((long) u16(b, at, false) << 16) | (u16(b, at + 2, false) & 0xFFFFL);
    }

    /** True when the orientation swaps width and height. */
    static boolean swapsAxes(int orientation) {
        return orientation >= 5;
    }

    /** Returns the image turned so that it shows upright. */
    static BufferedImage apply(BufferedImage src, int orientation) {
        if (orientation <= 1 || orientation > 8) {
            return src;
        }
        int w = src.getWidth();
        int h = src.getHeight();
        AffineTransform t = switch (orientation) {
            case 2 -> new AffineTransform(-1, 0, 0, 1, w, 0);
            case 3 -> new AffineTransform(-1, 0, 0, -1, w, h);
            case 4 -> new AffineTransform(1, 0, 0, -1, 0, h);
            case 5 -> new AffineTransform(0, 1, 1, 0, 0, 0);
            case 6 -> new AffineTransform(0, 1, -1, 0, h, 0);
            case 7 -> new AffineTransform(0, -1, -1, 0, h, w);
            default -> new AffineTransform(0, -1, 1, 0, 0, w);
        };
        boolean swap = swapsAxes(orientation);
        int type = src.getColorModel().hasAlpha()
                ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB;
        BufferedImage out = new BufferedImage(swap ? h : w, swap ? w : h, type);
        Graphics2D g = out.createGraphics();
        try {
            g.drawImage(src, t, null);
        } finally {
            g.dispose();
        }
        return out;
    }
}
