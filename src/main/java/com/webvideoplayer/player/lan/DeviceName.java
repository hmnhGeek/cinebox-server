package com.webvideoplayer.player.lan;

/**
 * A readable name for a device, guessed from what its browser says about itself. Only the fixed
 * words below are ever returned, so a device cannot put text of its own on the screen.
 */
final class DeviceName {

    private DeviceName() {
    }

    static String from(String userAgent) {
        String ua = userAgent == null ? "" : userAgent;
        String browser = browser(ua);
        return browser == null ? device(ua) : device(ua) + ", " + browser;
    }

    private static String device(String ua) {
        if (ua.contains("Web0S") || ua.contains("webOS.TV")) return "LG TV";
        if (ua.contains("Tizen") && ua.contains("TV")) return "Samsung TV";
        if (ua.contains("AFT") && ua.contains("Android")) return "Fire TV";
        if (ua.contains("SMART-TV") || ua.contains("SmartTV") || ua.contains("Android TV")
                || ua.contains("GoogleTV") || ua.contains("BRAVIA")) return "TV";
        if (ua.contains("iPhone")) return "iPhone";
        if (ua.contains("iPad")) return "iPad";
        if (ua.contains("Android")) return ua.contains("Mobile") ? "Android phone" : "Android tablet";
        if (ua.contains("Windows")) return "Windows PC";
        if (ua.contains("CrOS")) return "Chromebook";
        if (ua.contains("Macintosh")) return "Mac or iPad";   // iPads ask for desktop pages
        if (ua.contains("Linux")) return "Linux PC";
        return "Unknown device";
    }

    /** The order matters: most browsers also claim to be Chrome, and Chrome claims to be Safari. */
    private static String browser(String ua) {
        if (ua.contains("SamsungBrowser/")) return "Samsung Internet";
        if (ua.contains("Edg/") || ua.contains("EdgA/") || ua.contains("EdgiOS/")) return "Edge";
        if (ua.contains("OPR/") || ua.contains("OPT/")) return "Opera";
        if (ua.contains("Firefox/") || ua.contains("FxiOS/")) return "Firefox";
        if (ua.contains("Chrome/") || ua.contains("CriOS/")) return "Chrome";
        if (ua.contains("Safari/")) return "Safari";
        return null;
    }
}
