package com.gathin.tvhome;

import org.json.JSONException;
import org.json.JSONObject;
import java.util.Objects;

/** Sparse edits for one local file or one work/variant. The subscription owns the rest. */
final class PosterLayout {
    static final PosterLayout FOLLOW = new PosterLayout(-1, null, 0);
    final int position;
    final String fit;
    final int scale;

    private PosterLayout(int position, String fit, int scale) {
        this.position = position >= 0 && position < 4 ? position : -1;
        this.fit = "paper".equals(fit) || "contain".equals(fit) || "cover".equals(fit) ? fit : null;
        this.scale = WallpaperDesign.scale(scale);
    }

    static PosterLayout read(String saved) {
        if (saved == null || saved.isEmpty()) return FOLLOW;
        if (!saved.startsWith("{")) return FOLLOW.withPosition(PosterStyle.anchor(saved));
        try {
            JSONObject data = new JSONObject(saved);
            return new PosterLayout(PosterStyle.anchor(data.optString("layout","")), data.optString("fit",""),
                    WallpaperDesign.scale(data.opt("desktopScale")));
        } catch (JSONException invalid) { return FOLLOW; }
    }

    String encode() {
        String side = position < 0 ? "" : PosterStyle.LAYOUTS[position];
        if (fit == null && scale == 0) return side; // Keep existing position-only saves readable.
        try {
            JSONObject data = new JSONObject();
            if (position >= 0) data.put("layout", side);
            if (fit != null) data.put("fit", fit);
            if (scale > 0) data.put("desktopScale", scale);
            return data.toString();
        } catch (JSONException impossible) { throw new IllegalStateException(impossible); }
    }

    boolean follows() { return position < 0 && fit == null && scale == 0; }
    PosterLayout withPosition(int next) { return new PosterLayout(next, fit, scale); }
    PosterLayout withFit(String next) { return new PosterLayout(position, next, scale); }
    PosterLayout withScale(int next) { return new PosterLayout(position, fit, next); }

    @Override public boolean equals(Object object) {
        if (!(object instanceof PosterLayout)) return false;
        PosterLayout other = (PosterLayout) object;
        return position == other.position && scale == other.scale && Objects.equals(fit, other.fit);
    }

    @Override public int hashCode() { return Objects.hash(position, fit, scale); }
}
