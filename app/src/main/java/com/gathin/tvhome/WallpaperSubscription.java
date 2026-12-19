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
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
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
    private static volatile int pending;

    static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("oss_subscription", Context.MODE_PRIVATE);
    }

    static boolean busy() { return pending>0 || HttpsSubscription.busy() || HttpsIconFeeds.busy() || WallpaperPairReceiver.adding(); }

    static boolean connected(Context context) {
        return CloudIconSubscription.connected(context) || HttpsSubscription.enabled(context);
    }

    static void requestAll(Context context, boolean manual, java.util.function.Consumer<Boolean> done) {
        Context app = context.getApplicationContext();
        java.util.function.Consumer<Boolean> web=ossOk->HttpsSubscription.refresh(app,manual,webOk->{
            if (done!=null) done.accept(ossOk && webOk);
        });
        enqueue(app,manual,true,manual || CloudIconSubscription.automatic(app),true,null,null,web);
    }

    static boolean ossOk(Context app) {
        SharedPreferences p=prefs(app);
        for (OssRepositories.Repo r:OssRepositories.all(app)) if (p.getBoolean(r.key("failed"),false)) return false;
        return !CloudIconSubscription.automatic(app) || !p.getBoolean(CloudIconSubscription.FAILED,false);
    }

    static void runOnWorker(Runnable task) { WORK.execute(task); }

    /** Pairing can complete while Home is paused or its first unpaired check has already run. */
    static void startAfterPair(Context context) {
        Context app = context.getApplicationContext();
        try {
            WallpaperSyncJob.reconcile(app);
            if (WallpaperSyncJob.schedule(app,true)) return;
        } catch (RuntimeException unavailable) {
            Log.w(TAG, "initial sync job unavailable: " + unavailable.getClass().getSimpleName());
        }
        UI.post(() -> request(app,false,null));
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

    static WallpaperVersions versions(Context context,File file) {
        if(file==null) return null;
        String index=prefs(context).getString("index","[]");
        File folder=catalogFolder(context,index);
        return folder==null?null:CATALOG.versions(index,folder,file,LocalWallpapers.removed(context));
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
        return prefs(context).getString("status","已配对");
    }

    static void request(Context app,boolean manual,Runnable ready) {
        enqueue(app,manual,true,CloudIconSubscription.automatic(app),false,null,null,ok->{ if (ready!=null) ready.run(); });
    }

    static void updateRepository(Context app,String id,java.util.function.Consumer<Boolean> done) {
        enqueue(app,true,true,false,false,id,null,done);
    }

    static void refreshIcons(Context app,boolean manual,java.util.function.Consumer<Boolean> done) {
        refreshIcons(app,manual,null,done);
    }

    static void refreshIcons(Context app,boolean manual,String only,java.util.function.Consumer<Boolean> done) {
        enqueue(app,manual,false,true,true,null,only,done);
    }

    static void refreshPrivateIcons(Context app,String only,java.util.function.Consumer<Boolean> done) {
        enqueue(app,true,false,true,false,null,only,done);
    }

    static void initialRepository(Context app,String id,boolean icons,java.util.function.Consumer<Boolean> done) {
        enqueue(app,true,!icons,icons,false,id,null,done);
    }

    /** All sources share a serialized writer. A single-library action never joins a different request. */
    private static void enqueue(Context context,boolean manual,boolean wallpapers,boolean icons,boolean webIcons,
                                String repoId,String library,java.util.function.Consumer<Boolean> done) {
        Context app=context.getApplicationContext();
        pending++;
        WORK.execute(()->{
            boolean ok=true;
            boolean seen=false,checked=false,iconsOk=true;
            try {
                OssRepositories.hydrate(app);
                SharedPreferences p=prefs(app);
                for (OssRepositories.Repo repo:OssRepositories.all(app)) {
                    if (repoId!=null && !repo.id.equals(repoId) || library!=null && !repo.owns(library)) continue;
                    seen=true;
                    boolean walls=wallpapers && (manual || repo.automatic(p));
                    boolean art=icons && (manual || CloudIconSubscription.automatic(app));
                    if (!manual) {
                        long now=System.currentTimeMillis();
                        long delta=now-p.getLong(repo.key("attempt"),0);
                        if (delta>=0 && delta<(p.getBoolean(repo.key("failed"),false)?120000:60000)) walls=false;
                        long since=now-p.getLong(repo.key("icons.attempt"),0);
                        if (since>=0 && since<60000) art=false;
                    }
                    if (!walls && !art) continue;
                    if (walls) p.edit().putLong(repo.key("attempt"),System.currentTimeMillis()).apply();
                    if (art) {
                        checked=true;
                        p.edit().putLong(repo.key("icons.attempt"),System.currentTimeMillis()).apply();
                    }
                    OssWallpaperSource source;
                    List<WallpaperFeed.Item> objects;
                    try {
                        source=WallpaperPairReceiver.source(app,repo);
                        objects=source.list();
                    } catch (Exception | OutOfMemoryError e) {
                        if (walls) failed(p,repo,e);
                        if (art) iconsOk=false;
                        ok=false;
                        continue;
                    }
                    if (art) {
                        try {
                            if (!CloudIconSubscription.sync(app,repo,source,objects,library)) iconsOk=false;
                        } catch (Exception | OutOfMemoryError e) { iconsOk=false; }
                    }
                    if (walls) {
                        try {
                            syncWallpapers(app,p,source,objects,repo);
                            if (p.getBoolean(repo.key("failed"),false)) ok=false;
                        } catch (Exception | OutOfMemoryError e) { failed(p,repo,e); ok=false; }
                    }
                }
                if (webIcons && icons && (library==null || IconLibrary.web(library)) && HttpsIconFeeds.enabled(app)) {
                    checked=true;
                    seen=true;
                    if (!HttpsIconFeeds.sync(app,manual,library)) iconsOk=false;
                }
                if (checked) {
                    SharedPreferences.Editor edit=p.edit();
                    if (library==null || !iconsOk) edit.putBoolean(CloudIconSubscription.FAILED,!iconsOk);
                    if (iconsOk && library==null) edit.putLong(CloudIconSubscription.CHECKED,System.currentTimeMillis());
                    edit.apply();
                }
            } catch (RuntimeException | OutOfMemoryError error) {
                ok=false;
                Log.w(TAG,"Repository check failed: "+error.getClass().getSimpleName());
            } finally {
                boolean result=ok && iconsOk && (seen || wallpapers && repoId==null);
                UI.post(()->{ pending--; if (done!=null) done.accept(result); });
            }
        });
    }

    private static void failed(SharedPreferences p,OssRepositories.Repo repo,Throwable error) {
        String why=error instanceof WallpaperFeed.Failure?error.getMessage():"连接失败";
        p.edit().putBoolean(repo.key("failed"),true).putString(repo.key("status"),why+"   保留本地壁纸").apply();
        Log.w(TAG,"Wallpaper check failed: "+error.getClass().getSimpleName());
    }

    private static void syncWallpapers(Context context, SharedPreferences p, OssWallpaperSource source,
                                       List<WallpaperFeed.Item> objects,OssRepositories.Repo repo) throws Exception {
        String identity=repo.id,scope=repo.scope;
        boolean legacyBinding=repo.primary && !p.contains(WallpaperPairReceiver.BOUND_SOURCE);
        File folder = directory(context);
        if (folder == null) throw new WallpaperFeed.Failure("存储不可用");
        boolean sameCatalog = legacyBinding || identity.equals(p.getString(repo.key(CATALOG_SOURCE), ""));
        String catalogText = sameCatalog ? p.getString(repo.key("catalog"), "{}") : "{}";
        String catalogRevision = sameCatalog ? p.getString(repo.key("catalogETag"), "") : "";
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
        SharedPreferences.Editor changes = p.edit().putString(repo.key("status"), summary).putBoolean(repo.key("failed"), result.failed > 0 || result.emptyGuard);
        if (legacyBinding) changes.putString(WallpaperPairReceiver.BOUND_SOURCE, identity)
                .putString(LEGACY_SOURCE, identity);
        if (!result.emptyGuard) changes.putString(repo.key("catalog"), catalogText).putString(repo.key("catalogETag"), catalogRevision)
                .putString(repo.key(CATALOG_SOURCE), identity).putString("index", WallpaperIndex.write(index))
                .putLong(repo.key("success"), System.currentTimeMillis());
        java.util.Map<String,WallpaperReplacements.Change> upgrades = result.emptyGuard
                ? Collections.emptyMap() : WallpaperReplacements.resolve(titles,scope,index,folder,LocalWallpapers.removed(context));
        synchronized(WallpaperPlaylistStore.PRESET_WRITES) {
            if (!changes.commit()) throw new WallpaperFeed.Failure("无法保存清单");
            WallpaperReplacements.apply(context,upgrades);
        }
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
