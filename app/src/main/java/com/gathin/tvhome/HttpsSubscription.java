package com.gathin.tvhome;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.io.File;
import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;

/** A validated public gallery is registered only after its media and index commit together. */
final class HttpsSubscription {
    private static final String LEGACY="https.url", URLS="https.urls";
    private static volatile int pending;

    static final class Feed {
        final String url,id,scope,host;
        final boolean oss;
        Feed(String address,boolean asOss) throws Exception {
            URI uri=HttpsWallpaperSource.address(address);
            url=uri.toASCIIString();
            host=uri.getHost();
            id=OssWallpaperSource.digest(url);
            scope="https:"+id;
            oss=asOss || host.matches(".+[.]oss[.-][a-z0-9-]+[.]aliyuncs[.]com");
        }
        String key(String field) { return "https."+id+"."+field; }
        String label() {
            String path=URI.create(url).getPath().replaceFirst("/index[.]json$","");
            return URI.create(url).getAuthority()+(path.isEmpty()?"":path);
        }
        boolean automatic(SharedPreferences p) {
            return p.getBoolean(key("auto"),!url.equals(p.getString(LEGACY,"")) || p.getBoolean("https.auto",true));
        }
    }

    private HttpsSubscription() {}
    private static SharedPreferences prefs(Context app) { return WallpaperSubscription.prefs(app); }
    private static Set<String> urls(SharedPreferences p) {
        Set<String> urls=new LinkedHashSet<>(p.getStringSet(URLS,Collections.emptySet()));
        String old=p.getString(LEGACY,"");
        if (!old.isEmpty()) urls.add(old);
        return urls;
    }

    static List<Feed> all(Context app) {
        SharedPreferences p=prefs(app);
        List<Feed> list=new ArrayList<>();
        for (String url:new TreeSet<>(urls(p))) {
            try {
                String id=OssWallpaperSource.digest(url);
                list.add(new Feed(url,p.getBoolean("https."+id+".oss",false)));
            } catch (Exception ignored) { /* Invalid stored URLs are never contacted. */ }
        }
        return list;
    }

    static boolean busy() { return pending>0; }
    static boolean enabled(Context app) { return !urls(prefs(app)).isEmpty(); }
    static String host(Context app) { List<Feed> all=all(app); return all.isEmpty()?"":all.get(0).host; }
    static boolean automatic(Context app) {
        for (Feed f:all(app)) if (f.automatic(prefs(app))) return true;
        return false;
    }
    static void automatic(Context app,Feed f,boolean on) {
        prefs(app).edit().putBoolean(f.key("auto"),on).apply();
        WallpaperSyncJob.reconcile(app);
    }
    static String status(Context app) { return prefs(app).getString("https.status","未订阅"); }

    static boolean stop(Context app,String id) {
        if (busy()) return false;
        List<Feed> list=all(app);
        if (id==null && list.size()>1) return false;
        SharedPreferences p=prefs(app);
        for (Feed f:list) if (id==null || f.id.equals(id)) {
            Set<String> next=urls(p);
            next.remove(f.url);
            SharedPreferences.Editor edit=p.edit().putStringSet(URLS,next);
            if (f.url.equals(p.getString(LEGACY,""))) edit.remove(LEGACY).remove("https.auto");
            for (String name:new String[]{"auto","oss","failed","status","attempt","last"}) edit.remove(f.key(name));
            boolean ok=WallpaperStorage.disconnect(app,f.scope,edit);
            WallpaperSyncJob.reconcile(app);
            return ok;
        }
        return id==null;
    }

    static void refresh(Context app,boolean manual,Consumer<Boolean> ready) {
        request(app,all(app),manual,ready);
    }
    static void connect(Context app,String address,Consumer<Boolean> ready) {
        connect(app,address,false,ready);
    }
    static void connect(Context app,String address,boolean oss,Consumer<Boolean> ready) {
        try { request(app,Collections.singletonList(new Feed(address,oss)),true,ready); }
        catch (Exception invalid) { if (ready!=null) ready.accept(false); }
    }

    private static void request(Context context,List<Feed> feeds,boolean manual,Consumer<Boolean> ready) {
        if (feeds.isEmpty()) { if (ready!=null) ready.accept(true); return; }
        Context app=context.getApplicationContext();
        SharedPreferences p=prefs(app);
        pending++;
        WallpaperSubscription.runOnWorker(()->{
            String failure=null;
            try {
                for (Feed feed:feeds) {
                    long elapsed=System.currentTimeMillis()-p.getLong(feed.key("attempt"),0);
                    long cooldown=p.getBoolean(feed.key("failed"),false)?120000:60000;
                    if (!manual && (!feed.automatic(p) || elapsed>=0 && elapsed<cooldown)) continue;
                    try {
                        p.edit().putLong(feed.key("attempt"),System.currentTimeMillis()).apply();
                        File folder=WallpaperSubscription.directory(app);
                        List<WallpaperFeed.Item> before=WallpaperSubscription.items(app);
                        HttpsWallpaperSource source=new HttpsWallpaperSource(URI.create(feed.url));
                        WallpaperFeed.Result result=source.refresh(folder,before,WallpaperSubscription::decodes,after->{
                            Set<String> next=urls(p);
                            boolean fresh=next.add(feed.url);
                            SharedPreferences.Editor edit=p.edit().putStringSet(URLS,next)
                                    .putString("index",WallpaperIndex.write(after))
                                    .putLong(feed.key("last"),System.currentTimeMillis()).putBoolean(feed.key("failed"),false)
                                    .putString(feed.key("status"),"已更新");
                            if (fresh || feed.oss) edit.putBoolean(feed.key("oss"),feed.oss);
                            if (!edit.commit()) throw new WallpaperFeed.Failure("无法保存订阅");
                            WallpaperSubscription.retire(app,before);
                        });
                        Log.i("CoolTV.HTTPS","updated="+result.added+" reused="+result.kept+" bytes="+result.downloaded);
                    } catch (Exception | OutOfMemoryError problem) {
                        failure=problem instanceof WallpaperFeed.Failure?problem.getMessage():"无法读取 HTTPS 订阅";
                        p.edit().putBoolean(feed.key("failed"),true).putString(feed.key("status"),failure).apply();
                    }
                }
                p.edit().putString("https.status",failure==null?"已更新":failure).apply();
                WallpaperSyncJob.reconcile(app);
            } finally {
                boolean ok=failure==null;
                new Handler(Looper.getMainLooper()).post(()->{ pending--; if (ready!=null) ready.accept(ok); });
            }
        });
    }
}
