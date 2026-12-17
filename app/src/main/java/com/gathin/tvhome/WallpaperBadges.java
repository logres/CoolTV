package com.gathin.tvhome;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;

import androidx.core.graphics.PathParser;

/** Non-interactive marks. Personal state stays on the left, media on the right. */
final class WallpaperBadges extends View {
    enum Media {
        NONE, PLAY, PLAY_SOUND, STACK;

        static Media of(boolean video, boolean audio, int versions) {
            if (versions > 1) return STACK;
            if (!video) return NONE;
            return audio ? PLAY_SOUND : PLAY;
        }

        String describe(boolean favorite, int versions) {
            String text = this == STACK ? "，" + versions + " 个版本"
                    : this == PLAY_SOUND ? "，视频，带音轨" : this == PLAY ? "，视频" : "";
            return favorite ? text + "，已收藏" : text;
        }
    }

    private final Painter painter = new Painter();
    private Media media = Media.NONE;
    private boolean favorite;
    private int versions;
    private int order = -1;

    private WallpaperBadges(Context context) {
        super(context);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    static WallpaperBadges attach(FrameLayout card) {
        WallpaperBadges view = new WallpaperBadges(card.getContext());
        float density = card.getResources().getDisplayMetrics().density;
        int inset = Math.round(5 * density);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, Math.round(24 * density), Gravity.TOP);
        lp.setMargins(inset, inset, inset, 0);
        card.addView(view, lp);
        return view;
    }

    void bind(boolean favorite, boolean video, boolean audio, int versions) {
        this.favorite = favorite;
        this.versions = versions;
        media = Media.of(video, audio, versions);
        selection(-1);
    }

    // The upper left belongs to the action at hand. Keep the media mark on the right.
    void selection(int index) {
        order = index;
        setVisibility(index >= 0 || favorite || media != Media.NONE ? VISIBLE : GONE);
        invalidate();
    }

    String description() { return media.describe(favorite, versions); }

    @Override protected void onDraw(Canvas c) {
        float scale = getHeight() / 24f;
        if (order >= 0) painter.selection(c, scale, order);
        else if (favorite) painter.favorite(c, scale);
        painter.right(c, getWidth(), 0, scale, media, versions);
    }

    /** Both renderers use a 24-unit grid. Paths are cached, including on the film strip. */
    static final class Painter {
        private static final int PANEL = 0xde091528, WHITE = 0xfff7fbff;
        private static final Path STAR = PathParser.createPathFromPathData(
                "M12,4L14.5,9.1L20.1,9.9L16,13.9L17,19.5L12,16.9L7,19.5L8,13.9L3.9,9.9L9.5,9.1Z");
        private static final Path PLAY = PathParser.createPathFromPathData(
                "M6.5,5.3L18.2,12L6.5,18.7Z");
        private static final Path SOUND = PathParser.createPathFromPathData(
                "M4,9.2H7L11,5.3V18.7L7,14.8H4Z M14.2,9.1Q17,12 14.2,14.9 M16.9,6.3Q22.5,12 16.9,17.7");
        private static final Path STACK = PathParser.createPathFromPathData(
                "M4.5,9L12,4.5L19.5,9L12,13.5Z M4.5,12.3L12,16.8L19.5,12.3 M4.5,15.6L12,20.1L19.5,15.6");
        private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);

        Painter() {
            ink.setStrokeWidth(1.75f);
            ink.setStrokeJoin(Paint.Join.ROUND);
            ink.setStrokeCap(Paint.Cap.ROUND);
            ink.setTextSize(14);
            ink.setTypeface(Typeface.DEFAULT_BOLD);
        }

        void selection(Canvas c, float scale, int order) {
            c.save();
            c.scale(scale,scale);
            ink.setStyle(Paint.Style.FILL);
            ink.setColor(order == 0 ? PANEL : PosterRibbon.PAPER);
            c.drawCircle(12,12,12,ink);
            if (order == 0) {
                ink.setColor(0xccffffff);
                ink.setStyle(Paint.Style.STROKE);
                c.drawCircle(12,12,8.5f,ink);
            } else {
                String value = Integer.toString(order);
                ink.setColor(PosterStyle.INK);
                if (order > 99) ink.setTextSize(11);
                c.drawText(value, 12 - ink.measureText(value) / 2, 12 - (ink.ascent() + ink.descent()) / 2, ink);
                ink.setTextSize(14);
            }
            c.restore();
        }

        void favorite(Canvas c, float scale) {
            c.save();
            c.scale(scale, scale);
            ink.setStyle(Paint.Style.FILL);
            ink.setColor(PANEL);
            c.drawCircle(12, 12, 12, ink);
            ink.setColor(0xffffd77d);
            c.drawPath(STAR, ink);
            c.restore();
        }

        void right(Canvas c, float right, float top, float scale, Media media, int versions) {
            if (media == Media.NONE) return;
            String count = media == Media.STACK ? Integer.toString(versions) : null;
            float width = count != null ? 30 + ink.measureText(count) : media == Media.PLAY_SOUND ? 44 : 24;
            c.save();
            c.translate(right - width * scale, top);
            c.scale(scale, scale);
            ink.setStyle(Paint.Style.FILL);
            ink.setColor(PANEL);
            c.drawRoundRect(0, 0, width, 24, 6, 6, ink);
            ink.setColor(WHITE);
            ink.setStyle(Paint.Style.STROKE);
            if (count != null) {
                c.drawPath(STACK, ink);
                ink.setStyle(Paint.Style.FILL);
                c.drawText(count, 24, 12 - (ink.ascent() + ink.descent()) / 2, ink);
            } else {
                c.drawPath(PLAY, ink);
                if (media == Media.PLAY_SOUND) {
                    c.translate(20, 0);
                    c.drawPath(SOUND, ink);
                }
            }
            c.restore();
        }
    }
}
