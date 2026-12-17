package com.gathin.tvhome;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicBoolean;

/** Each source owns its cache. The automatic switch controls network access, never rendering. */
final class CloudIconSubscription {
    static final String CHANGE="appIconGeneration", LOCAL_SOURCE="local";
    static final String CHECKED="icons.checked", FAILED="icons.failed", AUTOMATIC="appIconsUseOss";
    static final String MODE="icon.mode", TAG="TvHome.Icons";
    private static final Object STATE=new Object();
    private static final AtomicBoolean QUEUED=new AtomicBoolean();
    private static final Snapshot UNLOADED=new Snapshot(Collections.emptyMap(),IconPlan.DEFAULT);
    private static volatile Snapshot current;

    static final class Snapshot {
        final Map<String,Revision> packs;
        final IconPlan plan;
        Snapshot(Map<String,Revision> all,IconPlan requested) {
            packs=Collections.unmodifiableMap(new LinkedHashMap<>(all));
            plan=IconPlan.ORIGINAL.equals(requested.mode) || IconPlan.BUILTIN.equals(requested.mode)
                    || packs.containsKey(requested.mode) ? requested : IconPlan.DEFAULT;
        }

        Map<String,CloudIconArtwork> pack(String id) {
            Revision pack=packs.get(id);
            return pack==null?Collections.emptyMap():pack.enabled;
        }

        int count(boolean local) {
            int n=0;
            for (Map.Entry<String,Revision> item:packs.entrySet())
                if (local?IconLibrary.local(item.getKey()):IconLibrary.remote(item.getKey())) n+=item.getValue().enabled.size();
            return n;
        }

        String source(String pkg,boolean builtin) {
            return plan.resolve(pack(plan.mode).containsKey(pkg),builtin);
        }

        CloudIconArtwork vector(String pkg,String source,CloudIconArtwork builtin) {
            return IconPlan.BUILTIN.equals(source)?builtin:pack(source).get(pkg);
        }

        boolean changed(Snapshot previous,String pkg) {
            return previous==null || !plan.mode.equals(previous.plan.mode)
                    || pack(plan.mode).get(pkg)!=previous.pack(plan.mode).get(pkg);
        }
    }

    static final class Revision {
        final String etag;
        final int bytes;
        final Map<String,CloudIconArtwork> enabled;

        Revision(CloudIconCache cache) {
            etag=cache.etag;
            bytes=cache.bytes.length;
            enabled=CloudIconArtwork.compile(CloudIconCatalog.parse(cache.bytes));
        }
    }

    static SharedPreferences prefs(Context context) { return WallpaperSubscription.prefs(context); }
    static boolean connected(Context context) { return WallpaperPairReceiver.paired(context) || HttpsIconFeeds.enabled(context); }

    static boolean automatic(Context context) { return prefs(context).getBoolean(AUTOMATIC,true); }

    static void automatic(Context context,boolean automatic) {
        prefs(context).edit().putBoolean(AUTOMATIC,automatic).apply();
        WallpaperSyncJob.reconcile(context);
    }

    static Snapshot snapshot(Context context) {
        Snapshot ready=current;
        if (ready!=null) return ready;
        if (QUEUED.compareAndSet(false,true)) {
            Context app=context.getApplicationContext();
            new Thread(()->ready(app),"CoolTV icons").start();
        }
        return UNLOADED;
    }

    static Snapshot ready(Context context) {
        synchronized (STATE) {
            if (current==null) reload(context);
            return current;
        }
    }

    static String cacheName(String scope) {
        if (LOCAL_SOURCE.equals(scope)) return "local-app-icons.v1";
        return scope.matches("[0-9a-f]{64}")?"oss-app-icons-"+scope+".v1":"oss-app-icons.v1";
    }

    private static File file(Context app,String scope,String id) {
        if (!IconLibrary.local(id) && !IconLibrary.remote(id)) throw new IllegalArgumentException();
        String name=IconLibrary.name(id);
        return new File(app.getNoBackupFilesDir(),cacheName(scope)+(name.isEmpty()?"":"."+name+".pack"));
    }

    private static void loadGroup(Context app,String scope,String id,Map<String,Revision> out) {
        String prefix=cacheName(scope)+".";
        File[] files=app.getNoBackupFilesDir().listFiles((parent,name)->name.startsWith(prefix) && name.endsWith(".pack"));
        List<String> ids=new ArrayList<>();
        ids.add(id);
        if (files!=null) for (File entry:files) {
            String key=entry.getName();
            if (key.length()<=prefix.length()+5) continue;
            String name=key.substring(prefix.length(),key.length()-5);
            if (IconLibrary.validName(name)) ids.add(id+":"+name);
        }
        for (String key:ids) {
            File path=file(app,scope,key);
            if (!path.isFile()) continue;
            try {
                Revision rev=new Revision(CloudIconCache.read(path));
                if (!rev.enabled.isEmpty()) out.put(key,rev);
            } catch (Exception | OutOfMemoryError failure) {
                Log.w(TAG,"Invalid cached library: "+failure.getClass().getSimpleName());
            }
        }
    }

    static void reload(Context app) {
        synchronized (STATE) {
            Map<String,Revision> all=new TreeMap<>();
            loadGroup(app,LOCAL_SOURCE,IconPlan.LOCAL,all);
            for (OssRepositories.Repo r:OssRepositories.all(app)) loadGroup(app,r.scope,r.iconId,all);
            for (HttpsIconFeeds.Feed f:HttpsIconFeeds.all(app)) {
                try {
                    Revision rev=new Revision(CloudIconCache.read(f.file(app)));
                    if (!rev.enabled.isEmpty()) all.put(f.id,rev);
                } catch (Exception | OutOfMemoryError unavailable) { /* A future refresh can repair a missing file. */ }
            }
            publish(app,all);
        }
    }

    static void updateWeb(Context app,String id,Revision revision) {
        if (!IconLibrary.web(id)) throw new IllegalArgumentException();
        synchronized (STATE) {
            Map<String,Revision> all=new TreeMap<>(ready(app).packs);
            if (revision==null) all.remove(id); else all.put(id,revision);
            publish(app,all);
        }
    }

    private static void publish(Context app,Map<String,Revision> all) {
        SharedPreferences store=prefs(app);
        IconPlan plan=IconPlan.read(store.getString(MODE,IconPlan.ORIGINAL),store.getString("icon.base",IconPlan.ORIGINAL));
        current=new Snapshot(all,plan);
        store.edit().putLong(CHANGE,store.getLong(CHANGE,0)+1).apply();
    }

    static Snapshot choose(Context app,String id) {
        synchronized (STATE) {
            Snapshot s=ready(app);
            if (!IconPlan.whole(id) || !IconPlan.ORIGINAL.equals(id) && !IconPlan.BUILTIN.equals(id)
                    && !s.packs.containsKey(id)) throw new IllegalArgumentException("图标库不可用");
            prefs(app).edit().putString(MODE,id).apply();
            publish(app,s.packs);
            return current;
        }
    }

    static int localCount(Context app) { return ready(app).count(true); }

    static void installLocal(Context app,byte[] bytes,String id,boolean replace) throws Exception {
        if (!IconLibrary.local(id)) throw new WallpaperFeed.Failure("本地图标库名称无效");
        CloudIconCache cache=new CloudIconCache("\"local\"",bytes);
        Revision next=new Revision(cache);
        if (next.enabled.isEmpty()) throw new WallpaperFeed.Failure("图标库没有启用的图标");
        synchronized (STATE) {
            Map<String,Revision> all=new TreeMap<>(ready(app).packs);
            if (!replace && all.containsKey(id)) throw new WallpaperFeed.Failure("已有同名库，请先确认替换");
            cache.write(file(app,LOCAL_SOURCE,id));
            all.put(id,next);
            publish(app,all);
        }
    }

    static void clearLocal(Context app,String id) throws Exception {
        if (!IconLibrary.local(id)) throw new IllegalArgumentException();
        synchronized (STATE) {
            Snapshot s=ready(app);
            Files.deleteIfExists(file(app,LOCAL_SOURCE,id).toPath());
            Map<String,Revision> all=new TreeMap<>(s.packs);
            all.remove(id);
            if (s.plan.mode.equals(id)) prefs(app).edit().putString(MODE,IconPlan.ORIGINAL).apply();
            publish(app,all);
        }
    }

    private static CloudIconCache fetch(WallpaperFeed.Source source,WallpaperFeed.Item item) throws Exception {
        if (!CloudIconCache.validObject(item.etag,item.size)) throw new IOException("invalid icon metadata");
        ByteArrayOutputStream out=new ByteArrayOutputStream((int)item.size);
        source.download(item,out);
        if (out.size()!=item.size) throw new IOException("incomplete icon object");
        return new CloudIconCache(item.etag,out.toByteArray());
    }

    static int importOnce(Context context,String id,boolean replace) throws Exception {
        if (IconLibrary.web(id)) {
            HttpsIconFeeds.Feed f=HttpsIconFeeds.find(context,id);
            if (f==null) throw new WallpaperFeed.Failure("找不到这个图标库");
            String target=HttpsIconFeeds.offline(context,f);
            installLocal(context,CloudIconCache.read(f.file(context)).bytes,target,replace);
            return ready(context).pack(target).size();
        }
        OssRepositories.Repo repo=OssRepositories.owner(context,id);
        if (repo==null) throw new WallpaperFeed.Failure("未找到 OSS 仓库");
        OssWallpaperSource source=WallpaperPairReceiver.source(context,repo);
        String key=IconPlan.OSS+id.substring(repo.iconId.length());
        WallpaperFeed.Item item=IconLibrary.catalogs(source.list(),key).get(key);
        if (item==null) throw new WallpaperFeed.Failure("OSS 仓库没有这个图标库");
        CloudIconCache cache=fetch(source,item);
        if (OssRepositories.find(context,repo.id)==null) throw new WallpaperFeed.Failure("OSS 仓库已变更");
        String target=IconLibrary.offline(id);
        installLocal(context,cache.bytes,target,replace);
        return ready(context).pack(target).size();
    }

    /** A partial update can neither download nor retire sibling packs. Network and disk failures are isolated. */
    static boolean sync(Context app,OssRepositories.Repo repo,WallpaperFeed.Source source,
                        List<WallpaperFeed.Item> objects,String only) throws IOException {
        String base=repo.iconId;
        if (only!=null && !repo.owns(only)) throw new IOException("wrong icon repository");
        String one=only==null?null:IconPlan.OSS+only.substring(base.length());
        Map<String,WallpaperFeed.Item> catalogs=IconLibrary.catalogs(objects,one);
        Map<String,Revision> before=ready(app).packs;
        Map<String,Revision> changed=new TreeMap<>();
        java.util.Set<String> keep=new java.util.HashSet<>();
        boolean ok=true;
        long bytes=0;
        for (Map.Entry<String,WallpaperFeed.Item> row:catalogs.entrySet()) {
            String id=base+row.getKey().substring(IconPlan.OSS.length());
            keep.add(id);
            WallpaperFeed.Item item=row.getValue();
            Revision old=before.get(id);
            try {
                if (!CloudIconCache.validObject(item.etag,item.size)) throw new IOException("invalid metadata");
                if (old!=null && item.etag.equals(old.etag)) {
                    if (item.size!=old.bytes) throw new IOException("invalid revision");
                    continue;
                }
                CloudIconCache cache=fetch(source,item);
                Revision next=new Revision(cache);
                bytes+=next.bytes;
                if (OssRepositories.find(app,repo.id)==null) return false;
                if (!next.enabled.isEmpty()) {
                    cache.write(file(app,repo.scope,id));
                    changed.put(id,next);
                } else keep.remove(id);
            } catch (Exception | OutOfMemoryError failure) {
                ok=false;
                Log.w(TAG,"Keeping previous pack: "+failure.getClass().getSimpleName());
            }
        }
        synchronized (STATE) {
            if (OssRepositories.find(app,repo.id)==null) return false;
            Map<String,Revision> all=new TreeMap<>(current.packs);
            for (String id:before.keySet()) {
                if (!repo.owns(id) || only!=null && !only.equals(id) || keep.contains(id)) continue;
                try {
                    Files.deleteIfExists(file(app,repo.scope,id).toPath());
                    all.remove(id);
                } catch (IOException failed) { ok=false; }
            }
            all.putAll(changed);
            if (!all.equals(current.packs)) publish(app,all);
        }
        Log.i(TAG,"checked libraries="+catalogs.size()+" downloadedBytes="+bytes+" complete="+ok);
        return ok;
    }
}
