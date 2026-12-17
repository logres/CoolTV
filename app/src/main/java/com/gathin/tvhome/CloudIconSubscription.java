package com.gathin.tvhome;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/** WallpaperSubscription's serial worker owns the disk cache and all accepted revisions. */
final class CloudIconSubscription {
    static final String CHANGE = "appIconGeneration";
    static final String LOCAL_SOURCE = "local";
    private static final String SOURCE = "appIconSource";
    private static final String TAG = "TvHome.Icons";
    private static final Snapshot EMPTY = new Snapshot("", 0, 0, Collections.emptyMap());
    private static final AtomicBoolean LOAD_QUEUED = new AtomicBoolean();
    private static volatile Snapshot current;

    static final class Snapshot {
        final String etag;
        final int count, bytes;
        private final Map<String, CloudIconArtwork> enabled;

        private Snapshot(String etag, int count, int bytes, Map<String, CloudIconArtwork> enabled) {
            this.etag = etag;
            this.count = count;
            this.bytes = bytes;
            this.enabled = enabled;
        }

        CloudIconArtwork find(String pkg) {
            return enabled.get(pkg);
        }

        private String summary() {
            return " count=" + count + " enabled=" + enabled.size() + " bytes=" + bytes;
        }
    }

    static Snapshot snapshot(Context context) {
        Snapshot ready = current;
        if (ready != null) return ready;
        if (LOAD_QUEUED.compareAndSet(false, true)) {
            Context app = context.getApplicationContext();
            WallpaperSubscription.runOnWorker(() -> load(app));
        }
        return EMPTY;
    }

    private static File file(Context context) {
        String scope = WallpaperSubscription.prefs(context).getString(SOURCE, "");
        return new File(context.getNoBackupFilesDir(), cacheName(scope));
    }

    static String cacheName(String scope) {
        if (LOCAL_SOURCE.equals(scope)) return "local-app-icons.v1";
        return scope.matches("[0-9a-f]{64}") ? "oss-app-icons-" + scope + ".v1" : "oss-app-icons.v1";
    }

    /** Switch the active snapshot on the same worker that owns icon reads and writes. */
    static void selectSource(Context context, String scope) {
        SharedPreferences prefs = WallpaperSubscription.prefs(context);
        if (scope.equals(prefs.getString(SOURCE, ""))) return;
        prefs.edit().putString(SOURCE, scope).apply();
        current = null;
        load(context);
        if (current == EMPTY) install(context, EMPTY);
    }

    static void restoreOfflineSource(Context context) {
        Context app = context.getApplicationContext();
        WallpaperSubscription.runOnWorker(() -> {
            if (!WallpaperPairReceiver.paired(app)
                    && new File(app.getNoBackupFilesDir(), cacheName(LOCAL_SOURCE)).isFile()) {
                selectSource(app, LOCAL_SOURCE);
            }
        });
    }

    private static Snapshot compile(CloudIconCache cache) {
        CloudIconCatalog catalog = CloudIconCatalog.parse(cache.bytes);
        Map<String, CloudIconArtwork> enabled = new HashMap<>();
        for (Map.Entry<String, List<CloudIconCatalog.VectorPath>> icon : catalog.enabled.entrySet()) {
            enabled.put(icon.getKey(), new CloudIconArtwork(icon.getValue()));
        }
        return new Snapshot(cache.etag, catalog.count, cache.bytes.length, Collections.unmodifiableMap(enabled));
    }

    private static void install(Context context, Snapshot next) {
        current = next;
        try {
            SharedPreferences prefs = WallpaperSubscription.prefs(context);
            prefs.edit().putLong(CHANGE, prefs.getLong(CHANGE, 0) + 1).apply();
        } catch (RuntimeException | OutOfMemoryError failure) {
            Log.w(TAG, "cached result=notification-failed error=" + failure.getClass().getSimpleName() + next.summary());
        }
    }

    private static void load(Context context) {
        if (current != null) return;
        Snapshot next;
        try {
            next = compile(CloudIconCache.read(file(context)));
        } catch (FileNotFoundException missing) {
            current = EMPTY;
            Log.i(TAG, "loaded result=missing" + EMPTY.summary());
            return;
        } catch (Exception | OutOfMemoryError failure) {
            current = EMPTY;
            Log.w(TAG, "loaded result=rejected error=" + failure.getClass().getSimpleName() + EMPTY.summary());
            return;
        }
        install(context, next);
        Log.i(TAG, "loaded result=accepted" + next.summary());
    }

    static void listUnavailable(Context context) {
        load(context);
        Log.i(TAG, "reused reason=list-unavailable downloadedBytes=0" + current.summary());
    }

    static void sync(Context context, WallpaperFeed.Source source, List<WallpaperFeed.Item> objects) {
        load(context);
        long listedBytes = 0;
        int downloadedBytes = 0;
        String stage = "metadata";
        try {
            WallpaperFeed.Item selected = null;
            for (WallpaperFeed.Item item : objects) {
                if (!OssWallpaperSource.ICONS_KEY.equals(item.key)) continue;
                if (selected != null) throw new IOException("duplicate icon object");
                selected = item;
            }
            if (selected == null) {
                Log.i(TAG, "reused reason=not-listed downloadedBytes=0" + current.summary());
                return;
            }
            listedBytes = selected.size;
            if (!CloudIconCache.validObject(selected.etag, listedBytes)) throw new IOException("icon object metadata");
            if (selected.etag.equals(current.etag)) {
                if (listedBytes != current.bytes) throw new IOException("icon object size changed under the same ETag");
                Log.i(TAG, "reused reason=etag downloadedBytes=0" + current.summary());
                return;
            }
            stage = "download";
            ByteArrayOutputStream payload = new ByteArrayOutputStream((int) listedBytes);
            try {
                source.download(selected, payload);
            } finally {
                downloadedBytes = payload.size();
            }
            if (downloadedBytes != listedBytes) throw new IOException("incomplete icon object");
            stage = "validate";
            CloudIconCache cache = new CloudIconCache(selected.etag, payload.toByteArray());
            Snapshot next = compile(cache);
            stage = "cache";
            cache.write(file(context));
            install(context, next);
            Log.i(TAG, "updated downloadedBytes=" + downloadedBytes + next.summary());
        } catch (Exception | OutOfMemoryError failure) {
            Log.w(TAG, "reused reason=update-failed stage=" + stage + " error=" + failure.getClass().getSimpleName()
                    + " listedBytes=" + listedBytes + " downloadedBytes=" + downloadedBytes + current.summary());
        }
    }
}
