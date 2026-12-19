package com.gathin.tvhome;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

final class WallpaperStorage {
    private static final String HISTORY="retired";
    final WallpaperRetirement plan;
    long total,covers,freed;

    private WallpaperStorage(WallpaperRetirement plan) { this.plan=plan; }

    private static List<WallpaperFeed.Item> index(SharedPreferences p) throws Exception {
        String raw=p.getString("index","[]");
        List<WallpaperFeed.Item> entries=WallpaperIndex.read(raw);
        if(new JSONArray(raw).length()!=entries.size()) throw new IOException("Incomplete index");
        return entries;
    }

    static boolean disconnect(Context app,String scope,SharedPreferences.Editor edit) {
        synchronized(WallpaperPlaylistStore.PRESET_WRITES) {
            try {
                List<WallpaperFeed.Item> items=index(WallpaperSubscription.prefs(app));
                for(WallpaperFeed.Item item:items)
                    if(!item.imported && item.sourceScope.equals(scope)) item.subscribed=false;
                if(!edit.putString("index",WallpaperIndex.write(items)).commit()) return false;
                WallpaperSubscription.runOnWorker(()->sweep(app,null));
                return true;
            } catch(Exception invalid) { return false; }
        }
    }

    private static void pin(Set<String> pins,String path) {
        if(path!=null && !path.isEmpty()) pins.add(new File(path).getName());
    }

    private static Set<String> pins(Context app) throws Exception {
        SharedPreferences p=PosterSlots.prefs(app);
        Set<String> protectedFiles=new HashSet<>();
        pin(protectedFiles,p.getString("active_video",""));
        pin(protectedFiles,PosterSlots.imageChoice(app));
        pin(protectedFiles,FixedWallpaper.path(app));
        pin(protectedFiles,FixedWallpaper.previous(app));
        JSONArray presets=new JSONArray(p.getString(WallpaperPlaylistStore.LIST_KEY,"[]"));
        for(int i=0;i<presets.length();i++) {
            JSONArray entries=presets.getJSONObject(i).getJSONArray("entries");
            for(int k=0;k<entries.length();k++) pin(protectedFiles,entries.getJSONObject(k).getString("path"));
        }
        return protectedFiles;
    }

    private static long size(File folder) {
        if(Files.isSymbolicLink(folder.toPath())) return 0;
        File[] files=folder.listFiles();
        long bytes=0;
        if(files!=null) for(File f:files)
            if(f.isFile() && !Files.isSymbolicLink(f.toPath())) bytes+=f.length();
        return bytes;
    }

    // Always re-read both the committed catalog and every preset before unlinking anything.
    private static WallpaperStorage run(Context app,List<WallpaperFeed.Item> before,boolean auto,String fingerprint)
            throws Exception {
        synchronized(WallpaperPlaylistStore.PRESET_WRITES) {
            SharedPreferences p=WallpaperSubscription.prefs(app);
            File folder=WallpaperSubscription.directory(app);
            if(folder==null || (!folder.isDirectory() && !folder.mkdirs())) throw new IOException("Storage unavailable");
            List<WallpaperFeed.Item> items=index(p);
            long now=System.currentTimeMillis();
            WallpaperRetirement plan=new WallpaperRetirement(folder,before==null?items:before,items,
                    pins(app),new JSONObject(p.getString(HISTORY,"{}")),now);
            WallpaperStorage result=new WallpaperStorage(plan);
            if(fingerprint!=null && !plan.fingerprint().equals(fingerprint))
                throw new IOException("Selection changed");
            if(auto || fingerprint!=null) {
                result.freed=plan.clear(now,!auto);
                String json=plan.history.toString();
                if(!json.equals(p.getString(HISTORY,"{}"))) p.edit().putString(HISTORY,json).commit();
                WallpaperSyncJob.scheduleCleanup(app,plan.history.length()!=0,plan.next,now);
            } else {
                File base=folder.getParentFile();
                result.total=size(folder)+size(new File(base,"wallpapers"))+size(new File(base,"video-wallpapers"));
                result.covers=size(new File(app.getCacheDir(),"wallpaper-covers"));
            }
            return result;
        }
    }

    static void sweep(Context app,List<WallpaperFeed.Item> before) {
        try { run(app,before,true,null); }
        catch(Exception failure) { android.util.Log.w("CoolTV.Storage","Cleanup deferred",failure); }
    }

    static WallpaperStorage inspect(Context app) throws Exception { return run(app,null,false,null); }
    static long clean(Context app,String fingerprint) throws Exception {
        if(fingerprint==null) throw new IOException("Confirmation missing");
        return run(app,null,false,fingerprint).freed;
    }

    // Read-only inventory for checking historic ADB transfers. Never accept paths for deletion.
    JSONObject report() throws Exception {
        JSONArray legacy=new JSONArray(),managed=new JSONArray();
        for(String name:plan.eligible.keySet()) managed.put(name);
        for(String dir:new String[]{"wallpapers","video-wallpapers"}) {
            File root=new File(plan.folder.getParentFile(),dir);
            if(Files.isSymbolicLink(root.toPath())) continue;
            File[] files=root.listFiles();
            if(files==null) continue;
            for(File file:files) {
                String name=file.getName();
                if(!plan.live.contains(name) && !plan.pins.contains(name) && file.isFile()
                        && !Files.isSymbolicLink(file.toPath()) && WallpaperFeed.validKey(OssWallpaperSource.PREFIX+name))
                    legacy.put(OssWallpaperSource.digest(dir+"/"+name));
            }
        }
        return WallpaperAgentProtocol.object("ok",true,"mediaBytes",total,"thumbnailBytes",covers,
                "reclaimable",plan.bytes,"protectedBytes",plan.protectedBytes,"fingerprint",plan.fingerprint(),
                "managed",managed,"unreferencedLegacyHashes",legacy);
    }

    static String format(long bytes) {
        if(bytes>=1073741824) return String.format(Locale.ROOT,"%.2f GiB",bytes/1073741824.0);
        if(bytes>=1048576) return String.format(Locale.ROOT,"%.1f MiB",bytes/1048576.0);
        return bytes==0?"0 B":((bytes+1023)/1024)+" KiB";
    }
}
