package com.gathin.tvhome;

import android.graphics.Bitmap;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.PixelCopy;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;

import androidx.media3.common.VideoSize;
import androidx.media3.exoplayer.ExoPlayer;

import java.io.File;

/**
 * One optional video surface below the usual artwork. Only the artwork is hidden, never
 * the Home controls or wallpaper tint. A session owns its surface and callbacks.
 * All view changes and player calls run on the application main thread.
 */
final class UhdLayer {
    private static final String TAG = "CoolTV.UHD";
    private final FrameLayout root, art;
    private final TextureView texture;
    private final Handler main = new Handler(Looper.getMainLooper());
    private Session current;
    private ImageView freeze;
    private Bitmap snapshot;
    private Runnable pendingChange;
    private File failed;
    private boolean closed;

    UhdLayer(FrameLayout root, FrameLayout art, TextureView texture) {
        this.root=root;
        this.art=art;
        this.texture=texture;
    }

    boolean owns(View view) { return current!=null && view==current.surface; }

    void enter(File file, ExoPlayer movie) {
        if (closed || current!=null || file.equals(failed) || !root.isShown() ||
                !root.isHardwareAccelerated() || root.getWidth()>=UhdMode.WIDTH ||
                Math.abs(root.getWidth()*9-root.getHeight()*16)>32) return;
        if (movie==null || !texture.isAvailable()) return;
        VideoSize size = movie.getVideoSize();
        if (!UhdMode.fits(size.width,size.height) || size.unappliedRotationDegrees!=0 ||
                Math.abs(size.pixelWidthHeightRatio-1f)>.001f) return;
        current = new Session(file,movie);
        current.attach();
    }

    // Coalesce repeated direction keys while the old frame is being covered.
    boolean deferChange(Runnable change) {
        failed=null;
        if (current==null) return false;
        pendingChange=change;
        current.leave(false);
        return true;
    }

    void leave(boolean refreshMovie) {
        failed=null;
        if (current!=null) current.leave(refreshMovie);
    }

    void forget(ExoPlayer player) {
        if (current!=null && player==current.movie) current.movie=null;
    }

    /** Media3 emits a first-frame event again after changing outputs. */
    boolean onFrame(ExoPlayer player) {
        Session s=current;
        if (s!=null && s.movie==player && s.routed) {
            if (!s.leaving) s.checkFrame(0);
            return true;
        }
        // Give TextureView a draw to latch the new output before removing its cover.
        ImageView old=freeze;
        if (old!=null) afterDraw(() -> { if (old==freeze && current==null) dismissFreeze(); });
        return false;
    }

    boolean recover(ExoPlayer player) {
        if (current==null || current.movie!=player || !current.routed || current.retry) return false;
        current.retry=true;
        current.fail();
        return true;
    }

    Bitmap snapshot() { return snapshot; }

    private void freeze(Bitmap bitmap) {
        if (freeze==null) {
            freeze=new ImageView(root.getContext());
            freeze.setScaleType(ImageView.ScaleType.CENTER_CROP);
            freeze.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            art.addView(freeze,new FrameLayout.LayoutParams(-1,-1));
        }
        snapshot=bitmap;
        freeze.setImageBitmap(bitmap);
    }

    void dismissFreeze() {
        if (freeze==null) return;
        art.removeView(freeze);
        freeze.setImageDrawable(null);
        freeze=null;
        snapshot=null;
    }

    private void afterDraw(Runnable action) {
        if (Build.VERSION.SDK_INT>=29 && root.isAttachedToWindow() && root.isHardwareAccelerated()) {
            // The bounded fallback also handles an Activity going off screen mid-handoff.
            Runnable once=new Runnable() {
                boolean ran;
                @Override public void run() {
                    if (ran) return;
                    ran=true;
                    main.removeCallbacks(this);
                    action.run();
                }
            };
            root.getViewTreeObserver().registerFrameCommitCallback(once);
            root.invalidate();
            main.postDelayed(once,160);
        } else root.postOnAnimation(() -> root.postOnAnimation(action));
    }

    void close() {
        closed=true;
        pendingChange=null;
        if (current!=null) {
            current.movie=null;
            current.finish();
        }
        dismissFreeze();
    }

    private final class Session implements SurfaceHolder.Callback {
        final File source;
        final SurfaceView surface=new SurfaceView(root.getContext());
        final Runnable timeout=this::fail;
        ExoPlayer movie;
        boolean started,routed,visible,leaving,checking,retry,covering;

        Session(File source, ExoPlayer movie) {
            this.source=source;
            this.movie=movie;
        }

        void attach() {
            try {
                surface.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                surface.setFocusable(false);
                surface.getHolder().setFixedSize(UhdMode.WIDTH,UhdMode.HEIGHT);
                surface.getHolder().addCallback(this);
                main.postDelayed(timeout,4000);
                root.addView(surface,root.indexOfChild(art),new FrameLayout.LayoutParams(-1,-1));
            } catch (RuntimeException | OutOfMemoryError e) { fail(); }
        }

        @Override public void surfaceCreated(SurfaceHolder holder) { }

        @Override public void surfaceChanged(SurfaceHolder holder,int format,int width,int height) {
            if (current!=this || leaving || started || !holder.getSurface().isValid()) return;
            if (width!=UhdMode.WIDTH || height!=UhdMode.HEIGHT) return;
            started=true;
            try {
                Bitmap frame=texture.getBitmap(Math.min(root.getWidth(),1920),Math.min(root.getHeight(),1080));
                if (frame==null) { fail(); return; }
                freeze(frame);
                afterDraw(() -> {
                    if (current!=this || leaving || movie==null) return;
                    routed=true;
                    try { movie.setVideoSurfaceView(surface); }
                    catch (RuntimeException e) { fail(); }
                });
            } catch (RuntimeException | OutOfMemoryError e) { fail(); }
        }

        @Override public void surfaceDestroyed(SurfaceHolder holder) {
            if (current==this && !leaving) fail();
        }

        // Release-to-surface isn't evidence of a latched frame. A tiny one-shot
        // readback keeps a blank or missing buffer hidden, including on slow TVs.
        void checkFrame(int attempt) {
            if (current!=this || leaving || visible || checking) return;
            checking=true;
            try {
                Bitmap sample=Bitmap.createBitmap(32,18,Bitmap.Config.ARGB_8888);
                PixelCopy.request(surface,sample,result -> {
                    checking=false;
                    if (current!=this || leaving || visible) return;
                    if (result==PixelCopy.SUCCESS && hasPicture(sample)) {
                        surface.postOnAnimation(() -> {
                            if (current!=this || leaving || visible) return;
                            visible=true;
                            main.removeCallbacks(timeout);
                            art.setAlpha(0f);
                            Log.i(TAG,"Video UHD surface visible");
                        });
                    } else if (attempt<8) {
                        main.postDelayed(() -> checkFrame(attempt+1),90);
                    } else fail();
                },main);
            } catch (RuntimeException | OutOfMemoryError e) { fail(); }
        }

        void fail() {
            if (current!=this) return;
            failed=source;
            Log.w(TAG,"Falling back to Home layer");
            leave(false);
        }

        void leave(boolean refreshMovie) {
            if (current!=this || leaving) return;
            leaving=true;
            main.removeCallbacks(timeout);
            // When returning to the menu use the current video frame, not the
            // one captured when entering fullscreen. Don't delay fast browsing.
            if (visible && movie!=null && refreshMovie && snapshot!=null) {
                try {
                    Bitmap latest=Bitmap.createBitmap(snapshot.getWidth(),snapshot.getHeight(),Bitmap.Config.ARGB_8888);
                    PixelCopy.request(surface,latest,result -> {
                        if (current!=this || covering) return;
                        if (result==PixelCopy.SUCCESS) freeze(latest);
                        cover();
                    },main);
                    main.postDelayed(this::cover,90);
                    return;
                } catch (RuntimeException | OutOfMemoryError ignored) { }
            }
            cover();
        }

        void cover() {
            if (current!=this || covering) return;
            covering=true;
            art.setAlpha(1f);
            if (visible || routed) afterDraw(this::finish);
            else finish();
        }

        void finish() {
            if (current!=this) return;
            main.removeCallbacks(timeout);
            surface.getHolder().removeCallback(this);
            current=null;
            if (movie!=null && routed) {
                try {
                    movie.setVideoTextureView(texture);
                    if (retry) movie.prepare();
                } catch (RuntimeException e) {
                    Log.w(TAG,"Restoring video output",e);
                    try { movie.prepare(); } catch (RuntimeException ignored) { }
                }
            } else if (!routed) dismissFreeze();
            root.removeView(surface);
            Runnable next=pendingChange;
            pendingChange=null;
            if (next!=null && !closed) next.run();
        }
    }

    private static boolean hasPicture(Bitmap sample) {
        int[] pixels=new int[32*18];
        sample.getPixels(pixels,0,32,0,0,32,18);
        for (int pixel : pixels) if ((pixel & 0x00f8f8f8)!=0) return true;
        return false;
    }
}
