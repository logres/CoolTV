package com.gathin.tvhome;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;

/** Direct, anonymous icon-file subscriptions. No wallpaper manifest, signed headers or OSS client. */
final class HttpsIconFeeds {
    private static final String URLS="icons.https.urls";
    private static volatile int pending;
    private HttpsIconFeeds() {}

    static final class Feed {
        final URI uri;
        final String id,url;
        final boolean oss;
        Feed(String input,boolean asOss) throws Exception {
            uri=HttpsWallpaperSource.address(input,true);
            url=uri.toASCIIString();
            id="https@"+OssWallpaperSource.digest(url);
            oss=asOss || uri.getHost().matches(".+[.]oss[.-][a-z0-9-]+[.]aliyuncs[.]com");
        }
        String key(String name) { return "icon."+id+"."+name; }
        String name() {
            String path=uri.getPath();
            String stem=path.substring(path.lastIndexOf('/')+1).replaceFirst("[.](coolicons|json)$","");
            return IconLibrary.validName(stem) && !stem.matches("(?i)icons|index|pack|default") ? stem : "订阅图标库";
        }
        File file(Context app) { return new File(app.getNoBackupFilesDir(),"icons-"+id+".v1"); }
    }

    static boolean busy() { return pending>0; }
    static boolean enabled(Context app) { return !urls(app).isEmpty(); }
    private static Set<String> urls(Context app) {
        return new LinkedHashSet<>(WallpaperSubscription.prefs(app).getStringSet(URLS,Collections.emptySet()));
    }
    static List<Feed> all(Context app) {
        SharedPreferences prefs=WallpaperSubscription.prefs(app);
        List<Feed> list=new ArrayList<>();
        for (String url:new TreeSet<>(urls(app))) {
            try {
                Feed f=new Feed(url,false);
                list.add(!f.oss && prefs.getBoolean(f.key("oss"),false)?new Feed(url,true):f);
            } catch (Exception ignored) { /* Invalid URLs stay off the network. */ }
        }
        return list;
    }
    static Feed find(Context app,String id) {
        for (Feed f:all(app)) if (f.id.equals(id)) return f;
        return null;
    }
    static String offline(Context app,Feed f) {
        String name=SourceNames.get(app,"icon",f.id,f.name());
        return "local:"+(IconLibrary.validName(name)?name:"订阅图标库");
    }

    static void refresh(Context app,Consumer<Boolean> done) {
        if (!enabled(app)) { done.accept(true); return; }
        pending++;
        WallpaperSubscription.runOnWorker(()->{
            boolean ok;
            try { ok=sync(app,true,null); }
            catch (RuntimeException | OutOfMemoryError error) { ok=false; }
            boolean result=ok;
            new Handler(app.getMainLooper()).post(()->{ pending--; done.accept(result); });
        });
    }

    /** Called on the same worker as the private bucket and local import writers. */
    static boolean sync(Context app,boolean manual,String only) {
        boolean success=true,found=only==null;
        for (Feed f:all(app)) {
            if (only!=null && !only.equals(f.id)) continue;
            found=true;
            if (!manual && !CloudIconSubscription.automatic(app)) break;
            if (download(app,f,manual)!=null) success=false;
        }
        return found && success;
    }

    static boolean safeTag(String tag) {
        return tag!=null && tag.matches("(?:W/)?\"[a-zA-Z0-9_.:+/=-]{1,128}\"");
    }

    private static String download(Context app,Feed f,boolean manual) {
        SharedPreferences p=WallpaperSubscription.prefs(app);
        long now=System.currentTimeMillis(),elapsed=now-p.getLong(f.key("attempt"),0);
        boolean failed=p.getBoolean(f.key("failed"),false);
        if (!manual && elapsed>=0 && elapsed<(failed?120000:60000)) return failed?"等待重试":null;
        try {
            CloudIconSubscription.Snapshot current=CloudIconSubscription.ready(app);
            CloudIconSubscription.Revision prior=current.packs.get(f.id);
            String tag=p.getString(f.key("tag"),"");
            boolean cached=prior!=null && prior.etag.equals(p.getString(f.key("hash"),"")) && f.file(app).isFile();
            ByteArrayOutputStream out=new ByteArrayOutputStream();
            String response=HttpsWallpaperSource.read(f.uri,out,CloudIconCatalog.MAX_BYTES,cached && safeTag(tag)?tag:null);
            SharedPreferences.Editor edit=p.edit().putLong(f.key("attempt"),now).putBoolean(f.key("failed"),false)
                    .putLong(f.key("checked"),System.currentTimeMillis());
            if (response==null) {
                edit.apply();
                return null;
            }
            byte[] bytes=out.toByteArray();
            String hash="\""+OssWallpaperSource.hex(MessageDigest.getInstance("SHA-256").digest(bytes))+"\"";
            CloudIconCache payload=new CloudIconCache(hash,bytes);
            CloudIconSubscription.Revision revision=cached && hash.equals(prior.etag)?prior:new CloudIconSubscription.Revision(payload);
            if (revision.enabled.isEmpty()) throw new WallpaperFeed.Failure("链接里没有启用的图标");
            if (revision!=prior) payload.write(f.file(app));
            Set<String> sites=urls(app);
            sites.add(f.url);
            edit.putStringSet(URLS,sites).putString(f.key("hash"),hash)
                    .putString(f.key("tag"),safeTag(response)?response:"")
                    .putBoolean(f.key("oss"),f.oss || p.getBoolean(f.key("oss"),false));
            if (!edit.commit()) throw new IOException("store");
            if (revision!=prior) CloudIconSubscription.updateWeb(app,f.id,revision);
            return null;
        } catch (Exception | OutOfMemoryError failure) {
            if (urls(app).contains(f.url))
                p.edit().putLong(f.key("attempt"),now).putBoolean(f.key("failed"),true).apply();
            return failure instanceof WallpaperFeed.Failure?failure.getMessage():"未能加载图标库，请检查地址和文件";
        }
    }

    static void connect(Context context,String input,boolean oss,Consumer<String> done) {
        Context app=context.getApplicationContext();
        pending++;
        WallpaperSubscription.runOnWorker(()->{
            String problem;
            try { problem=download(app,new Feed(input,oss),true); }
            catch (Exception failure) { problem="请填写有效的图标库 HTTPS 链接"; }
            WallpaperSyncJob.reconcile(app);
            String result=problem;
            new Handler(app.getMainLooper()).post(()->{ pending--; done.accept(result); });
        });
    }

    /** Unsubscribing leaves an independently selectable local copy. Never replace a namesake. */
    static void stop(Context context,String id,Consumer<String> done) {
        Context app=context.getApplicationContext();
        pending++;
        WallpaperSubscription.runOnWorker(()->{
            String problem=null;
            try {
                Feed feed=find(app,id);
                if (feed==null) throw new WallpaperFeed.Failure("没有这条订阅");
                CloudIconSubscription.Snapshot state=CloudIconSubscription.ready(app);
                String target=offline(app,feed);
                if (!state.pack(id).isEmpty()) {
                    if (!state.pack(target).isEmpty()) {
                        String stem=IconLibrary.name(target);
                        stem=stem.substring(0,Math.min(22,stem.length())).trim();
                        int n=2;
                        do { target="local:"+stem+" "+n++; } while (!state.pack(target).isEmpty());
                    }
                    CloudIconSubscription.installLocal(app,CloudIconCache.read(feed.file(app)).bytes,target,false);
                } else target=IconPlan.ORIGINAL;
                Set<String> next=urls(app);
                next.remove(feed.url);
                SharedPreferences.Editor edit=WallpaperSubscription.prefs(app).edit().putStringSet(URLS,next);
                for (String k:new String[]{"attempt","failed","checked","hash","tag","oss"}) edit.remove(feed.key(k));
                if (CloudIconSubscription.ready(app).plan.mode.equals(id)) edit.putString(CloudIconSubscription.MODE,target);
                if (!edit.commit()) throw new IOException("store");
                CloudIconSubscription.updateWeb(app,id,null);
                try { Files.deleteIfExists(feed.file(app).toPath()); } catch (IOException ignored) { }
            } catch (Exception | OutOfMemoryError failure) {
                problem=failure instanceof WallpaperFeed.Failure?failure.getMessage():"本地副本未能保存，请稍后重试";
            }
            WallpaperSyncJob.reconcile(app);
            String result=problem;
            new Handler(app.getMainLooper()).post(()->{ pending--; done.accept(result); });
        });
    }
}
