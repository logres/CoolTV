package com.gathin.tvhome;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;

/** The paper and narrow coloured edge used for native views with remote focus. */
final class PosterRibbon extends Drawable {
    static final int PAPER = 0xfffff8ed, SKY = 0xff96d6ff;
    private final Paint brush = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path paper = new Path(), stripe = new Path();
    private final int surface, marker;
    private int alpha = 255;

    PosterRibbon(int surface, int marker) {
        this.surface = surface;
        this.marker = marker;
    }

    private static void shape(Path path, Rect r, float left, float right, float slant) {
        path.rewind();
        path.moveTo(left+slant,r.top);
        path.lineTo(right+slant,r.top);
        path.lineTo(right,r.bottom);
        path.lineTo(left,r.bottom);
        path.close();
    }

    @Override protected void onBoundsChange(Rect r) {
        float slant = Math.min(r.height()*.163f, r.width()*.095f);
        float width = Math.min(r.height()*.081f, r.width()*.026f);
        shape(stripe,r,r.left,r.left+width,slant);
        shape(paper,r,r.left+width*1.8f,r.right-slant,slant);
    }

    @Override public void draw(Canvas canvas) {
        brush.setColor(marker);
        brush.setAlpha(Color.alpha(marker)*alpha/255);
        canvas.drawPath(stripe,brush);
        brush.setColor(surface);
        brush.setAlpha(Color.alpha(surface)*alpha/255);
        canvas.drawPath(paper,brush);
    }

    @Override public void setAlpha(int a) { alpha=a; invalidateSelf(); }
    @Override public void setColorFilter(ColorFilter filter) { brush.setColorFilter(filter); invalidateSelf(); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
