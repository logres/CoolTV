package com.gathin.tvhome;

import android.content.Context;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

/** A published presentation for one media revision. */
final class WallpaperDesign {
    private static final Pattern ACCENT = Pattern.compile("#[0-9a-fA-F]{6}");
    private static final Pattern OSS_DIGEST = Pattern.compile("[0-9a-fA-F]{32}(?:-[0-9]+)?");

    final String layout, foreground, accent, fit, mode;
    static final int MIN_SCALE = 70, MAX_SCALE = 100;
    // Absence keeps the dimensions adaptive when the menu changes sides.
    final int shade, desktopScale, tone;

    private WallpaperDesign(String layout, String foreground, String accent, int shade, String fit, String mode, int desktopScale, int tone) {
        this.layout = layout;
        this.foreground = foreground;
        this.accent = accent;
        this.shade = shade;
        this.fit = fit;
        this.mode = mode;
        this.desktopScale = desktopScale;
        this.tone = tone;
    }

    static WallpaperDesign forFile(Context context, File file) {
        return WallpaperSubscription.localDesign(context, file);
    }

    static WallpaperDesign automatic(int anchor, boolean white, String accent, int shade, String fit, int tone) {
        return read(PosterStyle.LAYOUTS[anchor], white ? "#FFFFFF" : "#161C2C", accent, shade, fit, "auto", 0, tone);
    }

    static int scale(Object value) {
        if (!(value instanceof Number)) return 0;
        double n = ((Number) value).doubleValue();
        return n >= MIN_SCALE && n <= MAX_SCALE && n == Math.rint(n) ? (int) n : 0;
    }

    static WallpaperDesign read(JSONObject input) {
        return input == null ? null : read(input.opt("layout"), input.opt("foreground"), input.opt("accent"),
                input.opt("shade"), input.opt("fit"), input.opt("mode"), scale(input.opt("desktopScale")),
                WallpaperTone.level(input.opt("tone")));
    }

    JSONObject json() throws JSONException {
        JSONObject result = new JSONObject().put("layout", layout).put("foreground", foreground)
                .put("accent", accent).put("shade", shade).put("fit", fit).put("mode", mode);
        if (desktopScale > 0) result.put("desktopScale", desktopScale);
        if (tone > 0) result.put("tone", tone);
        return result;
    }

    static WallpaperDesign read(Object layout, Object foreground, Object accent, Object shade, Object fit, Object mode) {
        return read(layout, foreground, accent, shade, fit, mode, 0, 0);
    }

    private static WallpaperDesign read(Object layout, Object foreground, Object accent, Object shade,
                                        Object fit, Object mode, int desktopScale, int tone) {
        if (!("left".equals(layout) || "right".equals(layout)
                || "bottom-left".equals(layout) || "bottom-right".equals(layout))
                || !("#FFFFFF".equals(foreground) || "#161C2C".equals(foreground))
                || !(accent instanceof String) || !ACCENT.matcher((String) accent).matches()
                || !(shade instanceof Number) || !("auto".equals(mode) || "manual".equals(mode))
                || !("cover".equals(fit) || "contain".equals(fit) || "paper".equals(fit))) return null;
        double opacity = ((Number) shade).doubleValue();
        if (!(opacity >= 0 && opacity <= 90 && opacity == Math.rint(opacity))) return null;
        return new WallpaperDesign((String) layout, (String) foreground, ((String) accent).toUpperCase(Locale.ROOT),
                (int) opacity, (String) fit, (String) mode, desktopScale, tone);
    }

    static boolean matchesEtag(String objectEtag, Object declaredEtag) {
        if (objectEtag == null || !(declaredEtag instanceof String)) return false;
        String actual = unquote(objectEtag);
        String declared = unquote((String) declaredEtag);
        return !actual.isEmpty() && (actual.equals(declared)
                || OSS_DIGEST.matcher(actual).matches() && actual.equalsIgnoreCase(declared));
    }

    private static String unquote(String value) {
        return value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")
                ? value.substring(1, value.length() - 1) : value;
    }

    @Override public boolean equals(Object other) {
        if (!(other instanceof WallpaperDesign)) return false;
        WallpaperDesign design = (WallpaperDesign) other;
        return tone == design.tone && desktopScale == design.desktopScale && shade == design.shade && layout.equals(design.layout) && foreground.equals(design.foreground)
                && accent.equals(design.accent) && fit.equals(design.fit) && mode.equals(design.mode);
    }

    @Override public int hashCode() {
        return Objects.hash(layout, foreground, accent, shade, fit, mode, desktopScale, tone);
    }
}
