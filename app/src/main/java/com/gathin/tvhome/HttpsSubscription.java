package com.gathin.tvhome;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.io.File;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** One public feed alongside the private OSS feed. The index is the only shared state. */
final class HttpsSubscription {
    static final String AUTO = "https.auto";
    private static final String URL = "https.url", LAST = "https.last", FAILED = "https.failed",
            ATTEMPT = "https.attempt", STATUS = "https.status";
    private static final List<Consumer<Boolean>> listeners = new ArrayList<>();
    private static String pending;

    private HttpsSubscription() {}

    static boolean busy() { return pending != null; }
    static String url(Context app) { return WallpaperSubscription.prefs(app).getString(URL,""); }
    static boolean enabled(Context app) { return !url(app).isEmpty(); }

    static String host(Context app) {
        try { return enabled(app) ? new URI(url(app)).getHost() : ""; }
        catch (Exception invalid) { return ""; }
    }

    static String status(Context app) {
        if (busy()) return "正在刷新";
        return WallpaperSubscription.prefs(app).getString(STATUS, enabled(app) ? "已订阅" : "未订阅");
    }

    static boolean automatic(Context app) {
        return WallpaperSubscription.prefs(app).getBoolean(AUTO,true);
    }

    /** Unlink only. Cached files remain playable from fixed selections and presets. */
    static boolean stop(Context app) {
        if (busy()) return false;
        boolean stopped=WallpaperSubscription.prefs(app).edit().remove(URL).remove(ATTEMPT)
                .remove(AUTO).remove(FAILED).remove(STATUS).remove(LAST).commit();
        if (stopped) WallpaperSyncJob.reconcile(app);
        return stopped;
    }

    static void refresh(Context app, boolean manual, Consumer<Boolean> ready) {
        SharedPreferences prefs = WallpaperSubscription.prefs(app);
        long elapsed = System.currentTimeMillis() - prefs.getLong(ATTEMPT,0);
        long cooldown = prefs.getBoolean(FAILED,false) ? 120000 : 60000;
        if (!enabled(app) || !manual && (!automatic(app) || elapsed >= 0 && elapsed < cooldown)) {
            if (ready != null) ready.accept(true);
            return;
        }
        connect(app, url(app), ready);
    }

    /** Called on the main thread. Only commit a new URL together with a complete, verified catalog. */
    static void connect(Context context, String address, Consumer<Boolean> ready) {
        Context app = context.getApplicationContext();
        URI endpoint;
        try { endpoint = HttpsWallpaperSource.address(address); }
        catch (WallpaperFeed.Failure invalid) { if (ready != null) ready.accept(false); return; }
        String next = endpoint.toASCIIString();
        if (enabled(app) && !url(app).equals(next) || busy() && !next.equals(pending)) {
            if (ready != null) ready.accept(false);
            return;
        }
        if (ready != null) listeners.add(ready);
        if (busy()) return;
        pending = next;
        SharedPreferences prefs = WallpaperSubscription.prefs(app);
        WallpaperSubscription.runOnWorker(() -> {
            boolean success = false;
            try {
                prefs.edit().putLong(ATTEMPT,System.currentTimeMillis()).apply();
                File folder = WallpaperSubscription.directory(app);
                List<WallpaperFeed.Item> before = WallpaperSubscription.items(app);
                HttpsWallpaperSource source = new HttpsWallpaperSource(endpoint);
                WallpaperFeed.Result result = source.refresh(folder,before,WallpaperSubscription::decodes,after -> {
                    if (!prefs.edit().putString(URL,next).putString("index",WallpaperIndex.write(after))
                            .putBoolean(FAILED,false).putLong(LAST,System.currentTimeMillis())
                            .putString(STATUS,"已更新").commit())
                        throw new WallpaperFeed.Failure("无法保存订阅");
                    WallpaperSubscription.retire(app,folder,before,after);
                });
                WallpaperSyncJob.reconcile(app);
                success = true;
                Log.i("CoolTV.HTTPS","updated=" + result.added + " reused=" + result.kept + " bytes=" + result.downloaded);
            } catch (Exception | OutOfMemoryError problem) {
                String message = problem instanceof WallpaperFeed.Failure ? problem.getMessage() : "无法读取 HTTPS 订阅";
                prefs.edit().putBoolean(FAILED,true).putString(STATUS,message).apply();
                Log.w("CoolTV.HTTPS","refresh failed " + problem.getClass().getSimpleName());
            } finally {
                final boolean completed = success;
                new Handler(Looper.getMainLooper()).post(() -> {
                    pending = null;
                    List<Consumer<Boolean>> done = new ArrayList<>(listeners);
                    listeners.clear();
                    for (Consumer<Boolean> callback : done) callback.accept(completed);
                });
            }
        });
    }
}
