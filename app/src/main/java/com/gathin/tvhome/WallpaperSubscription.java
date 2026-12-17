package com.gathin.tvhome;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageDecoder;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.os.Build;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONObject;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** The TV owns sync. Local imports and network sync share a serial worker. */
final class WallpaperSubscription {
    static final long INTERVAL = 30L * 60 * 1000;
    private static final String TAG = "TvHome.Subscription";
    private static final String CATALOG_SOURCE = "catalogSource";
    private static final String LEGACY_SOURCE = "legacyCloudSource";
    private static final ExecutorService WORK = Executors.newSingleThreadExecutor();
    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static final List<Runnable> WAITERS = new ArrayList<>();
    private static volatile boolean running, iconsRunning;

    static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("oss_subscription", Context.MODE_PRIVATE);
    }

    static boolean busy() { return running || iconsRunning || HttpsSubscription.busy(); }

    static boolean connected(Context context) {
        return WallpaperPairReceiver.paired(context) || HttpsSubscription.enabled(context);
    }

    static void requestAll(Context context, boolean manual, java.util.function.Consumer<Boolean> done) {
        Context app = context.getApplicationContext();
        java.util.function.Consumer<Boolean> web=ossOk->HttpsSubscription.refresh(app,manual,webOk->{
            if (done!=null) done.accept(ossOk && webOk);
        });
        if (!manual && WallpaperPairReceiver.paired(app) && !prefs(app).getBoolean("auto",true)) {
            if (CloudIconSubscription.useOss(app)) refreshIcons(app,false,web);
            else web.accept(true);
            return;
        }
        request(app,manual,()->web.accept(ossOk(app)));
    }

    static boolean ossOk(Context app) {
        SharedPreferences p=prefs(app);
        return !WallpaperPairReceiver.paired(app) || !p.getBoolean("failed",false)
                && (!CloudIconSubscription.useOss(app) || !p.getBoolean(CloudIconSubscription.FAILED,false));
    }

    static void runOnWorker(Runnable task) { WORK.execute(task); }

    /** Pairing can complete while Home is paused or its first unpaired check has already run. */
    static void startAfterPair(Context context) {
        Context app = context.getApplicationContext();
        try {
            WallpaperSyncJob.reconcile(app);
            if (WallpaperSyncJob.schedule(app)) return;
        } catch (RuntimeException unavailable) {
            Log.w(TAG, "initial sync job unavailable: " + unavailable.getClass().getSimpleName());
        }
        UI.post(() -> request(app, true, null));
    }

    static File directory(Context context) {
        File base = context.getExternalFilesDir(null);
        return base == null ? null : new File(base, "oss-wallpapers");
    }

    static File find(Context context, String name) {
        if (!WallpaperFeed.managed(name)) return null;
        File folder = directory(context);
        if (folder == null) return null;
        File file = new File(folder, name);
        return file.isFile() && file.length() > 0 && file.length() <= WallpaperFeed.MAX_BYTES ? file : null;
    }

    static boolean empty(Context context) {
        return "[]".equals(prefs(context).getString("index","[]"));
    }

    static List<WallpaperFeed.Item> items(Context context) {
        return WallpaperIndex.read(prefs(context).getString("index", "[]"));
    }

    // Sync keeps its own mutable Items. Browsers share the decoded, read-only copy only.
    private static final WallpaperCatalog CATALOG = new WallpaperCatalog(WallpaperIndex::read);

    private static File catalogFolder(Context context, String index) {
        File folder = CATALOG.knownFolder(index);
        return folder != null ? folder : directory(context);
    }

    static String localTitle(Context context, File file, String fallback) {
        if (file == null) return fallback;
        String index = prefs(context).getString("index", "[]");
        File folder = catalogFolder(context,index);
        return folder == null ? fallback : CATALOG.title(index,folder,file,fallback);
    }

    static WallpaperFeed.Item localItem(Context context, File file) {
        if (file == null) return null;
        String index = prefs(context).getString("index", "[]");
        File folder = catalogFolder(context,index);
        return folder == null ? null : CATALOG.lookup(index,folder,file);
    }

    static WallpaperDesign localDesign(Context context, File file) {
        WallpaperFeed.Item item = localItem(context, file);
        return item == null ? null : item.design;
    }

    static List<WallpaperWorks.Work> works(Context context) { return works(context,false); }

    static List<WallpaperWorks.Work> works(Context context, boolean strict) {
        return filteredWorks(context,LocalWallpapers.removed(context),false,strict);
    }

    static List<WallpaperWorks.Work> visibleWorks(Context context,Set<String> excluded,boolean removedOnly) {
        return filteredWorks(context,excluded,removedOnly,true);
    }

    private static List<WallpaperWorks.Work> filteredWorks(Context context,Set<String> excluded,
                                                          boolean removedOnly,boolean strict) {
        SharedPreferences settings = prefs(context);
        File folder = directory(context);
        return folder == null ? Collections.emptyList() :
                CATALOG.works(settings.getString("index", "[]"),folder,PosterSlots.choices(context),strict,excluded,removedOnly);
    }

    static String status(Context context) {
        if (running) return "正在同步 OSS…";
        if (!WallpaperPairReceiver.paired(context)) return "尚未配对";
        SharedPreferences p = prefs(context);
        long success = p.getLong("success", 0);
        String when = success == 0 || p.getBoolean("failed", false) ? "" : "   " + new SimpleDateFormat("HH:mm", Locale.CHINA).format(new Date(success));
        return p.getString("status", "已配对") + when;
    }

    // Calls originate from the main thread. A job, Home and the library can share one flight.
    static void request(Context context, boolean manual, Runnable ready) {
        if (running) {
            if (ready != null) WAITERS.add(ready);
            return;
        }
        Context app = context.getApplicationContext();
        SharedPreferences p = prefs(app);
        long elapsed = System.currentTimeMillis() - p.getLong("attempt", 0);
        long cooldown = p.getBoolean("failed", false) ? 120000 : 60000;
        if (!WallpaperPairReceiver.paired(app) || !manual &&
                (!p.getBoolean("auto", true) || elapsed >= 0 && elapsed < cooldown)) {
            if (ready != null) UI.post(ready);
            return;
        }
        if (ready != null) WAITERS.add(ready);
        running = true;
        WORK.execute(() -> {
            try {
                p.edit().putLong("attempt", System.currentTimeMillis()).apply();
                sync(app, p);
            } catch (Exception | OutOfMemoryError e) {
                String why = e instanceof WallpaperFeed.Failure ? e.getMessage() :
                        e instanceof java.io.IOException ? "连接失败" : "刷新失败";
                p.edit().putBoolean("failed", true).putString("status", why + "   保留本地壁纸").commit();
                Log.w(TAG, "sync failed: " + e.getClass().getSimpleName() + " " + why);
            } finally {
                UI.post(() -> {
                    running = false;
                    List<Runnable> done = new ArrayList<>(WAITERS);
                    WAITERS.clear();
                    for (Runnable callback : done) callback.run();
                });
            }
        });
    }

    /** Icon-only refresh also runs while wallpaper sync is paused. */
    static void refreshIcons(Context context,boolean manual,java.util.function.Consumer<Boolean> done) {
        Context app=context.getApplicationContext();
        SharedPreferences p=prefs(app);
        long elapsed=System.currentTimeMillis()-p.getLong(CloudIconSubscription.CHECKED,0);
        if (!WallpaperPairReceiver.paired(app) || !CloudIconSubscription.useOss(app) || iconsRunning
                || !manual && elapsed>=0 && elapsed<60000) {
            if (done!=null) UI.post(()->done.accept(!manual));
            return;
        }
        iconsRunning=true;
        runOnWorker(()->{
            boolean success=false;
            try {
                OssWallpaperSource source=WallpaperPairReceiver.source(app);
                String identity=source.scope();
                String scope=!p.contains(WallpaperPairReceiver.BOUND_SOURCE) || identity.equals(p.getString(LEGACY_SOURCE,""))
                        ? "" : identity;
                CloudIconSubscription.selectSource(app,scope);
                success=CloudIconSubscription.sync(app,source,source.list());
            } catch (Exception | OutOfMemoryError unavailable) { CloudIconSubscription.listUnavailable(app); }
            boolean result=success;
            UI.post(()->{
                iconsRunning=false;
                if (done!=null) done.accept(result);
            });
        });
    }

    private static void sync(Context context, SharedPreferences p) throws Exception {
        OssWallpaperSource source;
        String identity;
        String scope;
        boolean legacyBinding;
        List<WallpaperFeed.Item> objects;
        try {
            source = WallpaperPairReceiver.source(context);
            identity = source.scope();
            legacyBinding = !p.contains(WallpaperPairReceiver.BOUND_SOURCE);
            scope = legacyBinding || identity.equals(p.getString(LEGACY_SOURCE, "")) ? "" : identity;
            if (CloudIconSubscription.useOss(context)) CloudIconSubscription.selectSource(context, scope);
            objects = source.list();
        } catch (Exception | OutOfMemoryError failure) {
            CloudIconSubscription.listUnavailable(context);
            throw failure;
        }
        try {
            syncWallpapers(context, p, source, objects, identity, scope, legacyBinding);
        } finally {
            if (CloudIconSubscription.useOss(context)) CloudIconSubscription.sync(context, source, objects);
        }
    }

    private static void syncWallpapers(Context context, SharedPreferences p, OssWallpaperSource source,
                                       List<WallpaperFeed.Item> objects, String identity, String scope,
                                       boolean legacyBinding) throws Exception {
        File folder = directory(context);
        if (folder == null) throw new WallpaperFeed.Failure("存储不可用");
        boolean sameCatalog = legacyBinding || identity.equals(p.getString(CATALOG_SOURCE, ""));
        String catalogText = sameCatalog ? p.getString("catalog", "{}") : "{}";
        String catalogRevision = sameCatalog ? p.getString("catalogETag", "") : "";
        boolean catalogChanged = false;
        boolean listedCatalog = false;
        for (WallpaperFeed.Item object : objects) if (object.key.equals(OssWallpaperSource.PREFIX + "_catalog.v1.json")) {
            if (listedCatalog) throw new WallpaperFeed.Failure("作品目录重复");
            listedCatalog = true;
            if (object.etag.equals(catalogRevision)) continue;
            if (object.size<=0 || object.size>1024*1024) throw new WallpaperFeed.Failure("作品目录超出 1 MiB");
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            source.download(object, buffer);
            if (buffer.size() != object.size || buffer.size()>1024*1024) throw new WallpaperFeed.Failure("作品目录不完整");
            JSONObject root = new JSONObject(new String(buffer.toByteArray(), StandardCharsets.UTF_8));
            if (root.optInt("version") != 1) throw new WallpaperFeed.Failure("作品目录版本不支持");
            catalogText = root.getJSONObject("works").toString();
            catalogRevision = object.etag;
            catalogChanged = true;
        }
        if (!listedCatalog) throw new WallpaperFeed.Failure("缺少作品目录，已保留离线图库");
        JSONObject titles = new JSONObject(catalogText);
        List<WallpaperFeed.Item> scoped = new ArrayList<>(objects.size());
        for (WallpaperFeed.Item object : objects) {
            scoped.add(new WallpaperFeed.Item(object.key, object.etag, object.size, false, scope));
        }
        WallpaperIndex.select(titles,scoped);
        List<WallpaperFeed.Item> previous = items(context);
        Set<String> reservedOriginals = new HashSet<>();
        for (WallpaperFeed.Item item : previous) {
            if (!item.original.isEmpty() && (item.imported || !item.sourceScope.equals(scope))) {
                reservedOriginals.add(item.original);
            }
        }
        WallpaperFeed.Result result = WallpaperFeed.refresh(new WallpaperFeed.Source() {
            @Override public List<WallpaperFeed.Item> list() { return scoped; }
            @Override public void download(WallpaperFeed.Item item, java.io.OutputStream stream) throws Exception {
                source.download(item, stream);
            }
        }, folder, WallpaperIndex.cloud(previous, scope), reservedOriginals, WallpaperSubscription::decodes);
        int designs = 0, tones = 0;
        for (WallpaperFeed.Item item : result.items) {
            WallpaperIndex.annotate(item,titles.optJSONObject(item.catalogId()));
            if (item.design!=null) {
                designs++;
                if (item.subscribed && item.design.tone > 0) tones++;
            }
        }
        List<WallpaperFeed.Item> index = WallpaperIndex.mergeCloud(previous, result.items, scope);
        String summary = result.emptyGuard ? "仓库没有可用文件   已保留离线图库"
                : result.failed > 0 ? result.failed + " 项待重试   " + result.issue
                : result.added + result.adopted == 0 && result.removed == 0 ? (catalogChanged ? "已刷新作品目录" : "已是最新")
                : "同步 " + (result.added + result.adopted) + " 项" + (result.removed == 0 ? "" : "   移出 " + result.removed + " 项");
        SharedPreferences.Editor changes = p.edit().putString("status", summary).putBoolean("failed", result.failed > 0);
        if (legacyBinding) changes.putString(WallpaperPairReceiver.BOUND_SOURCE, identity)
                .putString(LEGACY_SOURCE, identity);
        if (!result.emptyGuard) changes.putString("catalog", catalogText).putString("catalogETag", catalogRevision)
                .putString(CATALOG_SOURCE, identity).putString("index", WallpaperIndex.write(index))
                .putLong("success", System.currentTimeMillis());
        if (!changes.commit()) throw new WallpaperFeed.Failure("无法保存清单");
        int visible = 0;
        List<WallpaperWorks.Work> groups = WallpaperWorks.group(result.items, PosterSlots.choices(context));
        for (WallpaperWorks.Work g : groups) {
            visible += g.variants.size();
        }
        Log.i(TAG, "synced count=" + result.items.size() + " downloaded=" + result.added + " bytes=" + result.downloaded
                + " excluded=" + result.excluded + " reused=" + result.kept + " linked=" + result.adopted + " removed=" + result.removed
                + " failed=" + result.failed + " designs=" + designs + " tones=" + tones + " visible=" + visible
                + " works=" + groups.size() + " " + summary);
        if (!result.emptyGuard) retire(context, folder, previous, index);
    }

    static boolean decodes(File file, WallpaperFeed.Item item) throws Exception {
        if (item.video()) return inspectVideo(file, item);
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getPath(), options);
        int w = options.outWidth, h = options.outHeight;
        if (w < 1 || h < 1 || w > 16384 || h > 16384 || (long) w * h > 64000000
                || !("image/jpeg".equals(options.outMimeType) || "image/png".equals(options.outMimeType)
                || "image/webp".equals(options.outMimeType))) return false;
        int sample = WallpaperSize.sampleSize(w, h, 1920, 1080);
        if (!WallpaperSize.accepted(w / sample, h / sample)) return false;
        Bitmap bitmap;
        if (Build.VERSION.SDK_INT >= 28) {
            bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(file), (decoder, info, source) -> {
                decoder.setTargetSampleSize(sample);
                decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                decoder.setOnPartialImageListener(error -> false);
            });
        } else {
            options.inJustDecodeBounds = false;
            options.inSampleSize = sample;
            bitmap = BitmapFactory.decodeFile(file.getPath(), options);
        }
        if (bitmap == null) return false;
        item.width = w; item.height = h;
        bitmap.recycle();
        return true;
    }

    /** Read the local container tracks without starting a decoder or playing sound. */
    private static boolean inspectVideo(File file, WallpaperFeed.Item item) throws Exception {
        MediaExtractor extractor = new MediaExtractor();
        boolean supported = false;
        try {
            extractor.setDataSource(file.getPath());
            for (int i = 0; i < extractor.getTrackCount(); i++) {
                MediaFormat meta = extractor.getTrackFormat(i);
                String mime = meta.getString(MediaFormat.KEY_MIME);
                if (mime == null) continue;
                if (mime.startsWith("audio/")) item.audio = true;
                if (!supported && ("video/avc".equals(mime) || "video/hevc".equals(mime))) {
                    int w = meta.getInteger(MediaFormat.KEY_WIDTH);
                    int h = meta.getInteger(MediaFormat.KEY_HEIGHT);
                    if (w < 1 || h < 1 || w > 4096 || h > 2400) continue;
                    item.width = w; item.height = h;
                    if (meta.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                        try { item.fps = meta.getInteger(MediaFormat.KEY_FRAME_RATE); }
                        catch (ClassCastException ignored) { item.fps = Math.round(meta.getFloat(MediaFormat.KEY_FRAME_RATE)); }
                    }
                    extractor.selectTrack(i);
                    supported = extractor.getSampleTime() >= 0;
                }
            }
            return supported;
        } finally {
            extractor.release();
        }
    }

    /** Start the grace period on removal, not on download. Pinned versions outlive the cloud key. */
    static void retire(Context context, File folder, List<WallpaperFeed.Item> before,
                       List<WallpaperFeed.Item> after) {
        try {
            SharedPreferences prefs = prefs(context);
            SharedPreferences library = context.getSharedPreferences("wallpaper_library", Context.MODE_PRIVATE);
            String pinned = library.getString("active_video", "") + library.getString("playlists_json", "")
                    + java.util.Objects.toString(PosterSlots.imageChoice(context),"") + FixedWallpaper.path(context);
            JSONObject history = new JSONObject(prefs.getString("retired", "{}"));
            JSONObject keep = WallpaperRetirement.remove(folder, before, after, pinned, history,
                    System.currentTimeMillis());
            prefs.edit().putString("retired", keep.toString()).apply();
        } catch (Exception ignored) { /* Retain on uncertainty. */ }
    }
}
