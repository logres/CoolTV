package com.gathin.tvhome;

import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.os.Build;

/** Icons are prepared only when the dock changes. Never tint a shared package drawable. */
final class PosterIcon {
    final Drawable image;
    final boolean monochrome;
    private PosterIcon(Drawable image, boolean monochrome) { this.image=image; this.monochrome=monochrome; }

    static PosterIcon from(Drawable source, Resources resources) {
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
                return new PosterIcon(new BitmapDrawable(resources,cut).mutate(),true);
            }
        } catch (RuntimeException | OutOfMemoryError ignored) { }
        return new PosterIcon(source,false);
    }

    void draw(Canvas canvas, float x, float y, float size, int color) {
        if (monochrome) image.setTint(color);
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
}
