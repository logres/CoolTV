package com.gathin.tvhome;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;
import android.os.Build;
import java.io.File;
import java.io.FileOutputStream;
import java.util.Arrays;
import java.util.Comparator;

/** Small disposable covers, shared by downloaded/library views; never original media. */
final class WallpaperThumbnailCache {
    private static final long LIMIT = 64L * 1024 * 1024;

    static Bitmap videoFrame(MediaMetadataRetriever source, int width, int height) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            return source.getScaledFrameAtTime(1_000_000,MediaMetadataRetriever.OPTION_CLOSEST_SYNC,width,height);
        }
        // Android 8.0 returns full frames. Downsample the cover without stretching it.
        Bitmap frame = null;
        try {
            frame = source.getFrameAtTime(1_000_000,MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
            if (frame == null) return null;
            float scale = Math.min(width/(float)frame.getWidth(),height/(float)frame.getHeight());
            if (scale >= 1) return frame;
            Bitmap small = Bitmap.createScaledBitmap(frame,Math.max(1,Math.round(frame.getWidth()*scale)),
                    Math.max(1,Math.round(frame.getHeight()*scale)),true);
            if (small != frame) frame.recycle();
            return small;
        } catch (OutOfMemoryError unavailable) {
            if (frame != null) frame.recycle();
            return null;
        }
    }

    static Bitmap local(Context context, File file, boolean video) {
        return WallpaperFrames.cover(context,file,video);
    }

    static String localKey(File file, long size, long stamp) {
        return "local-v1:" + file.getAbsolutePath() + ":" + size + ":" + stamp;
    }

    static String detailKey(String key, int width, int height) {
        return key + ":detail-fit-v3:" + width + "x" + height;
    }

    static String key(File file, String url) {
        // Use the exact same timestamp precision as WallpaperFeed.Item and the existing disk files.
        return file != null && file.isFile() ? localKey(file,file.length(),file.lastModified()) : "remote-v1:" + url;
    }
    private static File directory(Context context) { return new File(context.getCacheDir(), "wallpaper-covers"); }
    private static File file(Context context, String key) throws Exception {
        return new File(directory(context), OssWallpaperSource.digest(key) + ".jpg");
    }
    static Bitmap read(Context context, String key) {
        try {
            File file = file(context, key);
            if (!file.isFile()) return null;
            Bitmap result = BitmapFactory.decodeFile(file.getPath());
            if (result == null) file.delete();
            else if (System.currentTimeMillis() - file.lastModified() > 30 * 60 * 1000)
                file.setLastModified(System.currentTimeMillis());
            return result;
        } catch (Exception ignored) { return null; }
    }
    static void write(Context context, String key, Bitmap bitmap) {
        if (bitmap == null || bitmap.isRecycled()) return;
        File temp = null;
        try {
            File dir = directory(context); if (!dir.isDirectory() && !dir.mkdirs()) return;
            File target = file(context, key); if (target.isFile()) return;
            temp = File.createTempFile("cover-", ".tmp", dir);
            try (FileOutputStream out = new FileOutputStream(temp)) {
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 88, out)) return;
            }
            // Android renames within one directory atomically. Never lock readers behind JPEG compression.
            if (temp.renameTo(target)) trim(dir);
        } catch (Exception ignored) { }
        finally { if (temp != null && temp.exists()) temp.delete(); }
    }

    private static synchronized void trim(File dir) {
        File[] files = dir.listFiles((d, n) -> n.endsWith(".jpg"));
        if (files == null) return;
        long total = 0; for (File item : files) total += item.length();
        if (total <= LIMIT) return;
        Arrays.sort(files, Comparator.comparingLong(File::lastModified));
        for (File item : files) { long size = item.length(); if (item.delete()) total -= size; if (total <= LIMIT) break; }
    }
}
