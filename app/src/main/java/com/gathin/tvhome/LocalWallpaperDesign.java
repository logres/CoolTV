package com.gathin.tvhome;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageDecoder;
import android.media.MediaMetadataRetriever;
import android.os.Build;

import java.io.File;

/** A small, one-time scan of a local image or movie cover for an initial presentation. */
final class LocalWallpaperDesign {
    private static final int WIDTH = PosterSample.W, HEIGHT = PosterSample.H;
    private static final int SAMPLES = WIDTH * HEIGHT;
    private static final double SCREEN = 16.0 / 9.0;

    private LocalWallpaperDesign() {}

    static WallpaperDesign inspect(File file, WallpaperFeed.Item item) {
        Bitmap decoded = null;
        Bitmap sample = null;
        try {
            decoded = item.video() ? videoCover(file) : imageCover(file, item.width, item.height);
            if (decoded != null) {
                String fit = fit(decoded.getWidth(), decoded.getHeight());
                sample = Bitmap.createScaledBitmap(decoded, WIDTH, HEIGHT, true);
                int[] pixels = new int[SAMPLES];
                sample.getPixels(pixels, 0, WIDTH, 0, 0, WIDTH, HEIGHT);
                return PosterSample.recommend(pixels,item.video(),fit,decoded.getWidth()/(double)decoded.getHeight());
            }
        } catch (Exception | OutOfMemoryError ignored) {
            // A decoder can be unavailable while another video is playing. The import is still valid.
        } finally {
            if (sample != null && sample != decoded) sample.recycle();
            if (decoded != null) decoded.recycle();
        }
        return fallback(item);
    }

    static WallpaperDesign fallback(WallpaperFeed.Item item) {
        return WallpaperDesign.automatic(0,true,"#9CC5EA",76,fit(item.width,item.height),100);
    }

    private static Bitmap imageCover(File file, int width, int height) throws Exception {
        int divisor = 1;
        while (Math.max(width, height) / divisor > 192) divisor *= 2;
        final int sample = divisor;
        if (Build.VERSION.SDK_INT >= 28) {
            return ImageDecoder.decodeBitmap(ImageDecoder.createSource(file), (decoder, info, source) -> {
                decoder.setTargetSampleSize(sample);
                decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
            });
        }
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inSampleSize = sample;
        return BitmapFactory.decodeFile(file.getPath(), bounds);
    }

    private static Bitmap videoCover(File file) throws Exception {
        // Android 8.0 can only decode a full frame here. Keep import memory bounded on those TVs.
        if (Build.VERSION.SDK_INT < 27) return null;
        MediaMetadataRetriever source = new MediaMetadataRetriever();
        try {
            source.setDataSource(file.getAbsolutePath());
            return WallpaperThumbnailCache.videoFrame(source, 160, 90);
        } finally {
            source.release();
        }
    }

    static String fit(int width, int height) {
        if (width <= 0 || height <= 0) return "cover";
        double ratio = width / (height * SCREEN);
        return ratio < 1 / 1.23 || ratio > 1.23 ? "contain" : "cover";
    }
}
