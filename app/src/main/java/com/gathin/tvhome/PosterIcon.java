package com.gathin.tvhome;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;

import java.util.function.Supplier;

/** App artwork shared by the dock and app library. Only private silhouettes are tinted. */
final class PosterIcon {
    private final Drawable image;
    private final CloudIconArtwork vector;
    final boolean monochrome;
    private PosterIcon(Drawable image, boolean monochrome, CloudIconArtwork vector) {
        this.image=image;
        this.monochrome=monochrome;
        this.vector=vector;
    }

    static PosterIcon vector(CloudIconArtwork icon) { return new PosterIcon(null,true,icon); }

    static PosterIcon resolve(Context context, CloudIconSubscription.Snapshot snapshot, String pkg, String label,
                              Supplier<Drawable> fallback) {
        CloudIconArtwork builtin=BuiltinAppIcons.find(context,pkg,label);
        String source=snapshot.source(pkg,builtin!=null);
        return candidate(context,snapshot,pkg,builtin,source,fallback);
    }

    static PosterIcon candidate(Context context,CloudIconSubscription.Snapshot snapshot,String pkg,
                                CloudIconArtwork builtin,String source,Supplier<Drawable> fallback) {
        CloudIconArtwork artwork=snapshot.vector(pkg,source,builtin);
        if (artwork!=null) return new PosterIcon(null,true,artwork);
        Drawable app=null;
        try { app=fallback.get(); } catch (RuntimeException unavailable) { /* Try PackageManager. */ }
        android.content.pm.PackageManager pm=context.getPackageManager();
        if (app==null && pkg!=null) {
            try {
                android.content.pm.ApplicationInfo info=pm.getApplicationInfo(pkg,0);
                if (info.icon!=0 || builtin==null) app=info.loadIcon(pm);
            } catch (android.content.pm.PackageManager.NameNotFoundException | RuntimeException ignored) { }
        }
        if (builtin!=null && (app==null || isPlaceholder(pm,app))) return vector(builtin);
        if (app==null) app=pm.getDefaultActivityIcon();
        if (app==null) return null;
        return new PosterIcon(app,false,null);
    }

    private static boolean isPlaceholder(android.content.pm.PackageManager pm, Drawable icon) {
        Drawable fallback=pm.getDefaultActivityIcon();
        return fallback!=null && icon.getConstantState()!=null && icon.getConstantState()==fallback.getConstantState();
    }

    void draw(Canvas canvas, float x, float y, float size, int color) {
        draw(canvas, x, y, size, color, null);
    }

    private void draw(Canvas canvas, float x, float y, float size, int color, ColorFilter filter) {
        if (vector != null) {
            vector.draw(canvas, x, y, size, color, filter);
            return;
        }
        int w=image.getIntrinsicWidth(),h=image.getIntrinsicHeight();
        float scale = size;
        float halfW = scale / 2, halfH=halfW;
        if (w>0 && h>0) {halfW *= (float)w/Math.max(w,h);halfH *= (float)h/Math.max(w,h);}
        Rect saved=image.copyBounds();
        try {
            image.setBounds(Math.round(x-halfW),Math.round(y-halfH),Math.round(x+halfW),Math.round(y+halfH));
            image.draw(canvas);
        } finally { image.setBounds(saved); }
    }

    Drawable drawable(int normal, int focused) {
        return monochrome ? new IconDrawable(normal, focused) : image;
    }

    final class IconDrawable extends Drawable {
        private final int normal, focused;
        private int ink, alpha = 255;
        private ColorFilter filter;

        IconDrawable(int normal, int focused) {
            this.normal = normal;
            this.focused = focused;
            ink = normal;
        }

        void setFocused(boolean value) {
            int next = value ? focused : normal;
            if (ink == next) return;
            ink = next;
            invalidateSelf();
        }

        @Override public void draw(Canvas canvas) {
            Rect bounds = getBounds();
            int color = (ink & 0xffffff) | (((ink >>> 24) * alpha + 127) / 255 << 24);
            PosterIcon.this.draw(canvas, bounds.exactCenterX(), bounds.exactCenterY(),
                    Math.min(bounds.width(), bounds.height()), color, filter);
        }

        @Override public int getIntrinsicWidth() { return 24; }
        @Override public int getIntrinsicHeight() { return 24; }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }

        @Override public void setAlpha(int value) {
            alpha = value;
            invalidateSelf();
        }

        @Override public void setColorFilter(ColorFilter value) {
            filter = value;
            invalidateSelf();
        }
    }
}
