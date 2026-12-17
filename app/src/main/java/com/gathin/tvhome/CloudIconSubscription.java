package com.gathin.tvhome;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

final class CloudIconSubscription {
    static final String CHANGE = "appIconGeneration";
    static final String LOCAL_SOURCE = "local";
    private static final String SOURCE = "appIconSource";
    private static final String USE_OSS = "appIconsUseOss";
    private static final String MODE="icon.mode", BASE="icon.base", PICKS="icon.picks";
    private static final String TAG = "TvHome.Icons";
    private static final Revision EMPTY = new Revision("", 0, 0, Collections.emptyMap());
    private static final Snapshot UNLOADED = new Snapshot(EMPTY, EMPTY, true, IconPlan.DEFAULT);
    private static final AtomicBoolean LOAD_QUEUED = new AtomicBoolean();
    private static final Object STATE = new Object();
    private static final Object OSS = new Object();
    private static volatile Snapshot current;

    static final class Snapshot {
        private final Revision local, remote;
        private final boolean useOss;
        final IconPlan plan;

        private Snapshot(Revision local, Revision remote, boolean useOss, IconPlan plan) {
            this.plan=plan;
            this.local = local;
            this.remote = remote;
            this.useOss = useOss;
        }

        Map<String, CloudIconArtwork> localPack() { return local.enabled; }
        Map<String, CloudIconArtwork> cloudPack() {
            return useOss ? remote.enabled : Collections.emptyMap();
        }

        String source(String pkg,boolean builtin) {
            return plan.resolve(pkg,local.enabled.containsKey(pkg),cloudPack().containsKey(pkg),builtin);
        }

        CloudIconArtwork vector(String pkg,String source,CloudIconArtwork builtin) {
            if (IconPlan.LOCAL.equals(source)) return local.enabled.get(pkg);
            if (IconPlan.OSS.equals(source)) return cloudPack().get(pkg);
            return IconPlan.BUILTIN.equals(source) ? builtin : null;
        }

        boolean changed(Snapshot previous,String pkg) {
            if (previous==null) return true;
            if (!plan.foundation().equals(previous.plan.foundation()) ||
                    !plan.chosen(pkg).equals(previous.plan.chosen(pkg))) return true;
            return local.enabled.get(pkg)!=previous.local.enabled.get(pkg)
                    || cloudPack().get(pkg)!=previous.cloudPack().get(pkg);
        }
    }

    private static final class Revision {
        final String etag;
        final int count, bytes;
        final Map<String, CloudIconArtwork> enabled;

        Revision(String etag, int count, int bytes, Map<String, CloudIconArtwork> enabled) {
            this.etag = etag;
            this.count = count;
            this.bytes = bytes;
            this.enabled = enabled;
        }

        private String summary() {
            return " count=" + count + " enabled=" + enabled.size() + " bytes=" + bytes;
        }
    }

    static SharedPreferences prefs(Context context) {
        // Keep the preference file used by existing installs and desktop listeners.
        return context.getSharedPreferences("oss_subscription", Context.MODE_PRIVATE);
    }

    static boolean useOss(Context context) {
        return prefs(context).getBoolean(USE_OSS, true);
    }

    static void useOss(Context context, boolean enabled) {
        synchronized (STATE) {
            if (useOss(context) == enabled) return;
            load(context);
            prefs(context).edit().putBoolean(USE_OSS, enabled).apply();
            publish(context, current.local, current.remote);
        }
    }

    static Snapshot snapshot(Context context) {
        Snapshot ready = current;
        if (ready != null) return ready;
        if (LOAD_QUEUED.compareAndSet(false, true)) {
            Context app = context.getApplicationContext();
            new Thread(() -> {
                synchronized (STATE) {
                    load(app);
                }
            }, "CoolTV app icons").start();
        }
        return UNLOADED;
    }

    private static File file(Context context, String scope) {
        return new File(context.getNoBackupFilesDir(), cacheName(scope));
    }

    static String cacheName(String scope) {
        if (LOCAL_SOURCE.equals(scope)) return "local-app-icons.v1";
        return scope.matches("[0-9a-f]{64}") ? "oss-app-icons-" + scope + ".v1" : "oss-app-icons.v1";
    }

    static void selectSource(Context context, String scope) {
        synchronized (STATE) {
            SharedPreferences prefs = prefs(context);
            if (scope.equals(prefs.getString(SOURCE, ""))) {
                load(context);
                return;
            }
            Revision local = current == null ? read(context, LOCAL_SOURCE) : current.local;
            Revision remote = LOCAL_SOURCE.equals(scope) ? EMPTY : read(context, scope);
            prefs.edit().putString(SOURCE, scope).apply();
            publish(context, local, remote);
        }
    }

    static void restoreOfflineSource(Context context) {
        Context app = context.getApplicationContext();
        new Thread(() -> {
            synchronized (STATE) {
                if (!WallpaperPairReceiver.paired(app)) selectSource(app, LOCAL_SOURCE);
            }
        }, "CoolTV app icons").start();
    }

    static void installLocal(Context context, byte[] bytes) throws Exception {
        synchronized (STATE) {
            CloudIconCache cache = new CloudIconCache("\"local\"", bytes);
            Revision next = compile(cache);
            if (next.enabled.isEmpty()) {
                clearLocal(context);
                return;
            }
            cache.write(file(context, LOCAL_SOURCE));
            Revision remote = current == null ? readRemote(context) : current.remote;
            publish(context, next, remote);
        }
    }

    static void clearLocal(Context context) throws Exception {
        synchronized (STATE) {
            boolean removed = Files.deleteIfExists(file(context, LOCAL_SOURCE).toPath());
            if (!removed && current != null && current.local == EMPTY) return;
            Revision remote = current == null ? readRemote(context) : current.remote;
            publish(context, EMPTY, remote);
        }
    }

    static Snapshot ready(Context context) {
        synchronized (STATE) {
            load(context);
            return current;
        }
    }

    static Snapshot choose(Context context,String pkg,String value) {
        synchronized (STATE) {
            load(context);
            if (IconPlan.LOCAL.equals(value) && (pkg==null ? current.localPack().isEmpty() : !current.localPack().containsKey(pkg))
                    || IconPlan.OSS.equals(value) && (pkg==null ? current.cloudPack().isEmpty() : !current.cloudPack().containsKey(pkg)))
                throw new IllegalArgumentException("图标来源不可用");
            IconPlan next=pkg==null ? current.plan.select(value) : current.plan.pick(pkg,value);
            if (next.mode.equals(current.plan.mode) && next.base.equals(current.plan.base)
                    && next.picks.equals(current.plan.picks)) return current;
            prefs(context).edit().putString(MODE,next.mode).putString(BASE,next.base)
                    .putStringSet(PICKS,next.entries()).apply();
            publish(context,current.local,current.remote);
            return current;
        }
    }

    static int localCount(Context context) {
        synchronized (STATE) {
            load(context);
            return current.local.enabled.size();
        }
    }

    private static Revision compile(CloudIconCache cache) {
        CloudIconCatalog catalog = CloudIconCatalog.parse(cache.bytes);
        return new Revision(cache.etag, catalog.count, cache.bytes.length, CloudIconArtwork.compile(catalog));
    }

    private static void publish(Context context, Revision local, Revision remote) {
        SharedPreferences store=prefs(context);
        IconPlan plan=IconPlan.read(store.getString(MODE,IconPlan.AUTO),store.getString(BASE,IconPlan.AUTO),
                store.getStringSet(PICKS,Collections.emptySet()));
        current = new Snapshot(local,remote,useOss(context),plan);
        try {
            SharedPreferences prefs = prefs(context);
            prefs.edit().putLong(CHANGE, prefs.getLong(CHANGE, 0) + 1).apply();
        } catch (RuntimeException | OutOfMemoryError failure) {
            Log.w(TAG, "cached result=notification-failed error=" + failure.getClass().getSimpleName());
        }
    }

    private static void load(Context context) {
        if (current != null) return;
        Revision local = read(context, LOCAL_SOURCE);
        Revision remote = readRemote(context);
        publish(context, local, remote);
    }

    private static Revision readRemote(Context context) {
        String scope = prefs(context).getString(SOURCE, "");
        return LOCAL_SOURCE.equals(scope) ? EMPTY : read(context, scope);
    }

    private static Revision read(Context context, String scope) {
        try {
            Revision next = compile(CloudIconCache.read(file(context, scope)));
            Log.i(TAG, "loaded result=accepted" + next.summary());
            return next;
        } catch (FileNotFoundException missing) {
            return EMPTY;
        } catch (Exception | OutOfMemoryError failure) {
            Log.w(TAG, "loaded result=rejected error=" + failure.getClass().getSimpleName());
            return EMPTY;
        }
    }

    static void listUnavailable(Context context) {
        synchronized (STATE) {
            load(context);
            Log.i(TAG, "reused reason=list-unavailable downloadedBytes=0" + current.remote.summary());
        }
    }

    static void sync(Context context, WallpaperFeed.Source source, List<WallpaperFeed.Item> objects) {
        synchronized (OSS) {
            String scope;
            Revision remote;
            synchronized (STATE) {
                scope = prefs(context).getString(SOURCE, "");
                if (LOCAL_SOURCE.equals(scope) || !useOss(context)) return;
                load(context);
                remote = current.remote;
            }
            sync(context, source, objects, scope, remote);
        }
    }

    private static void sync(Context context, WallpaperFeed.Source source, List<WallpaperFeed.Item> objects,
                             String scope, Revision remote) {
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
                Log.i(TAG, "reused reason=not-listed downloadedBytes=0" + remote.summary());
                return;
            }
            listedBytes = selected.size;
            if (!CloudIconCache.validObject(selected.etag, listedBytes)) throw new IOException("icon object metadata");
            if (selected.etag.equals(remote.etag)) {
                if (listedBytes != remote.bytes) throw new IOException("icon object size changed under the same ETag");
                Log.i(TAG, "reused reason=etag downloadedBytes=0" + remote.summary());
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
            Revision next = compile(cache);
            stage = "cache";
            synchronized (STATE) {
                if (!useOss(context) || !scope.equals(prefs(context).getString(SOURCE, ""))) return;
                cache.write(file(context, scope));
                publish(context, current.local, next);
            }
            Log.i(TAG, "updated downloadedBytes=" + downloadedBytes + next.summary());
        } catch (Exception | OutOfMemoryError failure) {
            Log.w(TAG, "reused reason=update-failed stage=" + stage + " error=" + failure.getClass().getSimpleName()
                    + " listedBytes=" + listedBytes + " downloadedBytes=" + downloadedBytes + remote.summary());
        }
    }
}
