package com.gathin.tvhome;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;
import android.util.DisplayMetrics;
import android.util.LruCache;
import java.io.File;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/** Local, read-only display frames shared by Home, the grid, the playlist editor and detail.
 * Eviction drops references only: a card may still be displaying the same bitmap. */
final class WallpaperFrames {
    private static LruCache<String,Bitmap> cache(int megabytes) {
        return new LruCache<String,Bitmap>(megabytes * 1024 * 1024) {
            @Override protected int sizeOf(String key, Bitmap b) { return Math.max(1,b.getAllocationByteCount()); }
        };
    }

    private static ThreadPoolExecutor worker(int pending) {
        ThreadPoolExecutor executor = new ThreadPoolExecutor(1,1,20,TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(pending),new ThreadPoolExecutor.DiscardOldestPolicy());
        executor.allowCoreThreadTimeOut(true);
        return executor;
    }

    private static final LruCache<String,Bitmap> SMALL = cache(14), LARGE = cache(17);
    private static final Executor IMAGES = worker(2), VIDEOS = worker(2), WRITE = worker(2), WARM = worker(1);
    private static final AtomicBoolean warming = new AtomicBoolean();
    private static final Executor VARIANTS=worker(8);

    // Only the visible strip and its immediate neighbors request covers. Videos in the
    // strip never own a player. Prefer a frame from the live preview over a second decode.
    static void requestCover(Context context,File file,String key,boolean video,boolean diskOnly,
                             java.util.function.BooleanSupplier current,Consumer<Bitmap> deliver) {
        Context app=context.getApplicationContext();
        VARIANTS.execute(()->{
            if(!current.getAsBoolean() || !key.equals(WallpaperThumbnailCache.key(file,null))) return;
            Bitmap b=read(app,file,video,key,480,270,false,diskOnly);
            if(b!=null && current.getAsBoolean()) deliver.accept(b);
        });
    }

    static void rememberFrame(Context context,String key,Bitmap b) {
        if(b==null || key==null || b.isRecycled() || SMALL.get(key)!=null) return;
        SMALL.put(key,b);
        Context app=context.getApplicationContext();
        WRITE.execute(()->WallpaperThumbnailCache.write(app,key,b));
    }

    static void trim() { SMALL.evictAll(); LARGE.evictAll(); }

    static Bitmap peek(String key) { return key == null ? null : SMALL.get(key); }

    static Bitmap cover(Context context, File file, boolean video) {
        if (file == null || Thread.currentThread().isInterrupted()) return null;
        String key = WallpaperThumbnailCache.key(file,null);
        return key.startsWith("local-v1:") ? read(context,file,video,key,480,270,false,false) : null;
    }

    /** Preload existing thumbnails only. Never spin up a second video decoder for arrow keys. */
    static void warmDisk(Context app, File file, boolean video) {
        String key = WallpaperThumbnailCache.key(file,null);
        if (key.startsWith("local-v1:")) read(app,file,video,key,480,270,false,true);
    }

    private static String detailKey(Context context, String key) {
        DisplayMetrics m = context.getResources().getDisplayMetrics();
        return WallpaperThumbnailCache.detailKey(key,Math.min(1920,m.widthPixels),Math.min(1080,m.heightPixels));
    }

    static Bitmap best(Context context, String key) {
        Bitmap hd = LARGE.get(detailKey(context,key));
        return hd == null ? peek(key) : hd;
    }

    static void show(Context context, PreviewRequest<Bitmap> request, File file, String key, boolean video,
                     Bitmap visible, Consumer<Bitmap> deliver) {
        Context app = context.getApplicationContext();
        DisplayMetrics m = context.getResources().getDisplayMetrics();
        int w = Math.min(1920,m.widthPixels), h = Math.min(1080,m.heightPixels);
        String detail = WallpaperThumbnailCache.detailKey(key,w,h);
        Bitmap ready = LARGE.get(detail);
        if (ready != null) {
            request.cancel();
            deliver.accept(ready);
            return;
        }
        Bitmap first = visible != null && !visible.isRecycled() ? visible : peek(key);
        request.show(first,video ? VIDEOS : IMAGES, () -> {
            if (!key.equals(WallpaperThumbnailCache.key(file,null))) return null;
            return read(app,file,video,detail,w,h,true,false);
        },deliver);
    }

    private static Bitmap read(Context context, File file, boolean video, String key,
                               int width, int height, boolean detail, boolean diskOnly) {
        LruCache<String,Bitmap> memory = detail ? LARGE : SMALL;
        Bitmap hot = memory.get(key);
        if (hot != null) return hot;
        try {
            Bitmap frame = WallpaperThumbnailCache.read(context,key);
            boolean missing = frame == null;
            if (missing) {
                if (diskOnly || Thread.currentThread().isInterrupted()) return null;
                frame = decode(file,video,width,height);
            }
            if (frame == null) return null;
            float fit = Math.min(width/(float)frame.getWidth(),height/(float)frame.getHeight());
            if (fit < 1) frame = Bitmap.createScaledBitmap(frame,Math.max(1,Math.round(frame.getWidth()*fit)),
                    Math.max(1,Math.round(frame.getHeight()*fit)),true);
            frame.prepareToDraw();
            memory.put(key,frame);
            if (missing) {
                Bitmap saved = frame;
                Context app = context.getApplicationContext();
                WRITE.execute(() -> WallpaperThumbnailCache.write(app,key,saved));
            }
            return frame;
        } catch (Exception | OutOfMemoryError unavailable) { return null; }
    }

    private static Bitmap decode(File file, boolean video, int width, int height) throws Exception {
        if (video) {
            MediaMetadataRetriever source = new MediaMetadataRetriever();
            try {
                source.setDataSource(file.getAbsolutePath());
                return WallpaperThumbnailCache.videoFrame(source,width,height);
            } finally { try { source.release(); } catch (Exception ignored) { } }
        }
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getPath(),o);
        if (o.outWidth <= 0 || o.outHeight <= 0) return null;
        o.inSampleSize = 1;
        while (o.outWidth / (o.inSampleSize * 2) >= width || o.outHeight / (o.inSampleSize * 2) >= height)
            o.inSampleSize *= 2;
        o.inJustDecodeBounds = false;
        return BitmapFactory.decodeFile(file.getPath(),o);
    }

    /** One local pass when Home settles. Never download media or start video decoding in the background. */
    static void prime(Context context) {
        if (!warming.compareAndSet(false,true)) return;
        Context app = context.getApplicationContext();
        WARM.execute(() -> {
            try {
                File folder = WallpaperSubscription.directory(app);
                if (folder == null) return;
                List<WallpaperWorks.Work> all = WallpaperSubscription.works(app,true);
                for (int i=0;i<Math.min(12,all.size());i++)
                    warmCover(app,folder,all.get(i).selected,i>=6);
            } finally { warming.set(false); }
        });
    }

    private static void warmCover(Context app, File folder, WallpaperFeed.Item item, boolean diskOnly) {
        try {
            File file = item.local(folder);
            String key = WallpaperThumbnailCache.localKey(file,item.size,item.stamp);
            read(app,file,item.video(),key,480,270,false,diskOnly || item.video());
        } catch (Exception ignored) { }
    }
}
