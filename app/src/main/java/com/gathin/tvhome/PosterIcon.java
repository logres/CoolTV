package com.gathin.tvhome;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.os.Build;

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
        return IconPlan.AUTO.equals(source) ? from(app,context.getResources()) : new PosterIcon(app,false,null);
    }

    private static boolean isPlaceholder(android.content.pm.PackageManager pm, Drawable icon) {
        Drawable fallback=pm.getDefaultActivityIcon();
        return fallback!=null && icon.getConstantState()!=null && icon.getConstantState()==fallback.getConstantState();
    }

    private static PosterIcon from(Drawable source, Resources resources) {
        if (source == null) return null;
        try {
            Drawable original = source;
            boolean system = false;
            if (Build.VERSION.SDK_INT >= 33 && source instanceof AdaptiveIconDrawable) {
                Drawable mono = ((AdaptiveIconDrawable)source).getMonochrome();
                if (mono != null) { original = mono; system=true; }
            }
            final int n=84;
            int[] pixels=new int[n*n];
            Bitmap sample=Bitmap.createBitmap(n,n,Bitmap.Config.ARGB_8888);
            try {
                Rect saved=original.copyBounds();
                try {
                    original.setBounds(0,0,n,n);
                    original.draw(new Canvas(sample));
                } finally { original.setBounds(saved); }
                sample.getPixels(pixels,0,n,0,0,n,n);
            } finally { sample.recycle(); }
            int[] mask=PosterGlyph.silhouette(pixels,n,system);
            if (mask != null) {
                int l=n,t=n,r=0,b=0;
                for(int i=0;i<mask.length;i++) if ((mask[i]>>>24)>32) {
                    l=Math.min(l,i%n); r=Math.max(r,i%n); t=Math.min(t,i/n); b=Math.max(b,i/n);
                }
                Bitmap cut=Bitmap.createBitmap(mask,t*n+l,n,r-l+1,b-t+1,Bitmap.Config.ARGB_8888);
                return new PosterIcon(new BitmapDrawable(resources,cut).mutate(), true, null);
            }
        } catch (RuntimeException | OutOfMemoryError ignored) { }
        return new PosterIcon(source, false, null);
    }

    void draw(Canvas canvas, float x, float y, float size, int color) {
        draw(canvas, x, y, size, color, null);
    }

    private void draw(Canvas canvas, float x, float y, float size, int color, ColorFilter filter) {
        if (vector != null) {
            vector.draw(canvas, x, y, size, color, filter);
            return;
        }
        if (monochrome) {
            image.setTint(color);
            image.setColorFilter(filter);
        }
        int w=image.getIntrinsicWidth(),h=image.getIntrinsicHeight();
        float scale = (monochrome ? .86f : 1f) * size;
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
