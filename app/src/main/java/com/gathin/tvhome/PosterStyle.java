package com.gathin.tvhome;

/** The four anchors are stable. Only the selected app expands in a bottom bar. */
final class PosterStyle {
    static final String[] LAYOUTS = {"left", "right", "bottom-left", "bottom-right"};
    static final String[] TITLES = {"左侧", "右侧", "左下", "右下"};
    static final int INK = 0xff161c2c;
    static final int WHITE = 0xffffffff;
    final int anchor, text, accent, marker, onAccent, shade, scale;
    final boolean row, right;
    final String fit;

    // Keep the 4.0 preference keys even when the cache path or the recommended position changes.
    static String layoutKey(WallpaperFeed.Item item, java.io.File file) {
        if (file == null) return null;
        return item == null ? "local:" + file.getAbsolutePath()
                : "variant:" + item.workId() + "/" + item.variantId();
    }

    static int anchor(String value) {
        for (int i = 0; i < LAYOUTS.length; i++) if (LAYOUTS[i].equals(value)) return i;
        return -1;
    }

    PosterStyle(WallpaperDesign design, int override) {
        this(design, PosterLayout.FOLLOW.withPosition(override), false);
    }

    PosterStyle(WallpaperDesign design, PosterLayout local, boolean video) {
        int override = local.position;
        int suggested = design == null ? 0 : anchor(design.layout);
        anchor = override < 0 || override > 3 ? Math.max(0, suggested) : override;
        row = anchor >= 2;
        right = (anchor & 1) == 1;
        String published = design == null ? "cover" : design.fit;
        String selected = local.fit == null ? published : local.fit;
        fit = video && "paper".equals(selected) ? "contain" : selected;
        boolean paper = "paper".equals(fit);
        int normal = defaultScale(fit, row);
        boolean autoMoved = paper && design != null && "auto".equals(design.mode) && anchor != suggested;
        int preset = design != null && design.desktopScale > 0 && fit.equals(published) && !autoMoved
                ? design.desktopScale : normal;
        scale = local.scale > 0 ? local.scale : preset;
        text = paper && !fit.equals(published) ? INK
                : design == null || "#FFFFFF".equals(design.foreground) ? WHITE : INK;
        marker = design == null ? WHITE : 0xff000000 | Integer.parseInt(design.accent.substring(1), 16);
        // Light text over dark art gets an ivory focus surface and an artwork-coloured stripe.
        accent = design != null && "auto".equals(design.mode) && text == WHITE
                ? 0xff000000 | tint(255, marker >> 16) << 16 | tint(250, marker >> 8) << 8 | tint(243,marker)
                : marker;
        onAccent = textOn(accent);
        // A local override can move letters onto a busy part of a previously safe picture.
        int depth = design == null ? 76 : design.shade;
        boolean shifted = suggested != anchor || !fit.equals(published);
        int safe = shifted ? normal : preset;
        int contrast = scale > safe ? Math.round(73f * (scale - safe) / (100 - safe)) : 0;
        shade = paper ? Math.max(contrast, fit.equals(published) ? depth : 0)
                : shifted ? Math.max(depth, 73) : depth;
    }

    static int defaultScale(String fit, boolean row) {
        return "paper".equals(fit) ? (row ? 73 : 78) : 100;
    }

    private static int tint(int base, int value) { return Math.round(.92f * base + .08f * (value & 255)); }

    private static double linear(int v) {
        double c = (v & 255) / 255.0;
        return c <= .04045 ? c / 12.92 : Math.pow((c + .055) / 1.055, 2.4);
    }

    static double luminance(int rgb) {
        return .2126 * linear(rgb >> 16) + .7152 * linear(rgb >> 8) + .0722 * linear(rgb);
    }

    static int textOn(int rgb) {
        double l = luminance(rgb) + .05;
        if (1.05 / l >= 4.5) return WHITE;
        return l / (luminance(INK) + .05) >= 4.5 ? INK : 0xff000000;
    }

    // A single transform for images and TextureViews. Translation is relative to the centre.
    // Paper gets its own white canvas and padding, so its outer surface always stays full-size.
    float surfaceScale(boolean full) { return full || "paper".equals(fit) ? 1f : scale / 100f; }
    float offsetX(boolean full) {
        return row ? 0f : (1f - surfaceScale(full)) * (right ? -.5f : .5f);
    }
    float offsetY(boolean full) {
        return (1f - surfaceScale(full)) * (row ? -.5f : -.12f);
    }

    // left, top, width, height in the 1920 × 1080 design space. Preserve legacy 1498/1402 px bounds.
    float[] paperBounds(float aspect) {
        int percent = "paper".equals(fit) ? scale : defaultScale("paper",row);
        float width = Math.round(19.2f * percent);
        float maxHeight = row ? Math.max(864f, 10.8f * percent) : 1080;
        float height = Math.min(maxHeight, width / Math.max(.01f, aspect));
        width = Math.min(width, height * aspect);
        float x = row ? (1920 - width) / 2 : right ? 0 : 1920 - width;
        return new float[]{x, (maxHeight - height) * .38f, width, height};
    }

    float appStart(int position, int selected, int count) {
        if (!row) return right ? 1431 : 98;
        float full = 298 + (count - 1) * 117;
        float origin = right ? 1822 - full : 98;
        return origin + 117 * position + (position > selected ? 200 : 0);
    }

    float appWidth(int position, int selected) { return row ? position == selected ? 298 : 98 : 392; }

    float appTop(int position) { return row ? 908 : 325 + 101 * position; }

    float toolsLeft() { return right == row ? 98 : 1431; }
}
