package com.gathin.tvhome;

import android.content.Context;
import android.content.SharedPreferences;
import com.gathin.tvhome.WallpaperPlaylistStore.Entry;
import com.gathin.tvhome.WallpaperPlaylistStore.Playlist;
import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The live subscription and up to five independent local presets. */
final class PosterSlots {
    static final String ALL = "poster:all";
    static final int COUNT = 5;
    static final String LAST_FIXED = "poster_last_fixed_source";


    private PosterSlots() {}

    static String number(int oneBased) {
        return oneBased < 10 ? "0"+oneBased : Integer.toString(oneBased);
    }

    static boolean builtin(String id) {
        return ALL.equals(id);
    }

    static String imageChoice(Context c) {
        SharedPreferences local=prefs(c);
        if(local.contains(Config.WALLPAPER_CHOICE_KEY))
            return local.getString(Config.WALLPAPER_CHOICE_KEY,null);
        return c.getSharedPreferences(Config.SETTINGS_NAME,Context.MODE_PRIVATE)
                .getString(Config.WALLPAPER_CHOICE_KEY,null);
    }

    static Map<String,Object> choices(Context context) {
        Map<String,Object> result=new java.util.HashMap<>();
        for (Map.Entry<String,?> e:WallpaperSubscription.prefs(context).getAll().entrySet())
            if(e.getKey().startsWith("variant:")) result.put(e.getKey(),e.getValue());
        for (Map.Entry<String,?> e:prefs(context).getAll().entrySet())
            if(e.getKey().startsWith("variant:")) result.put(e.getKey(),e.getValue());
        return result;
    }

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("wallpaper_library",Context.MODE_PRIVATE);
    }

    static void pin(Context context,File file,boolean video,String title,WallpaperFeed.Item live,String slotId) throws java.io.IOException {
        pin(context,file,video,title,live,slotId,true);
    }

    // One editor for the authoritative state. The rotation clock is only a derived resume hint.
    static void pin(Context context,File file,boolean video,String title,WallpaperFeed.Item live,
                    String slotId,boolean wait) throws java.io.IOException {
        SharedPreferences.Editor media=prefs(context).edit();
        stagePin(context,media,file,video,title,live,slotId);
        if (!wait) media.apply();
        else if (!media.commit()) throw new java.io.IOException();
    }

    static void stagePin(Context context, SharedPreferences.Editor media,File file,boolean video,
                         String title,WallpaperFeed.Item live,String slotId) throws java.io.IOException {
        if (!file.isAbsolute() || !file.isFile() || file.length()==0) throw new java.io.IOException();
        if (video) {
            media.putString("video_title_"+file.getName(),title);
            media.putString("active_video",file.getAbsolutePath());
        } else {
            File base=Config.dir(context);
            if (base==null) throw new java.io.IOException();
            File selected=WallpaperRotation.findLocal(new File(base,"wallpapers"),file.getName());
            if (selected==null) selected=WallpaperSubscription.find(context,file.getName());
            if (selected==null && Config.WALLPAPER_NAME.equals(file.getName())) selected=new File(base,Config.WALLPAPER_NAME);
            if (!file.equals(selected)) throw new java.io.IOException();
            media.putString(Config.WALLPAPER_CHOICE_KEY,file.getName());
            media.remove("active_video");
        }
        if (slotId==null) media.remove(PosterSlots.LAST_FIXED);
        else media.putString(PosterSlots.LAST_FIXED,slotId).putBoolean(PlaylistStart.modeKey(slotId),true);
        media.remove(WallpaperPlaylistStore.ACTIVE_KEY);
        FixedWallpaper.leave(media);
        // A numbered preset owns its version. Walking through it must not rewrite the All channel.
        if (live!=null && builtin(slotId)) media.putString(live.preferenceKey(),live.variantId());
    }

    static final class Channel {
        final int number;
        int intervalSeconds;
        boolean random;
        final String id,name;
        final List<Entry> entries;
        int index;
        Channel(int number, Playlist team, List<Entry> entries) {
            intervalSeconds=team.intervalSeconds; random=team.random;
            this.number=number; this.id=team.id; this.name=team.name; this.entries=entries;
        }
        boolean empty() { return entries.isEmpty(); }
        String path() { return empty()?null:offset(0).path; }
        Entry offset(int delta) { return entries.get(Math.floorMod(index+delta,entries.size())); }
        boolean locate(String path) {
            if (path!=null) for (int i=0;i<entries.size();i++) {
                if (entries.get(i).path.equals(path)) { index=i; return true; }
            }
            return false;
        }
    }

    static List<Channel> channels(Context context) {
        Context app=context.getApplicationContext();
        WallpaperPlaylistStore store=new WallpaperPlaylistStore(app);
        List<Channel> result=new ArrayList<>();
        Playlist all=source(app,ALL);
        if (all!=null) result.add(new Channel(0,all,all.entries));
        for (Playlist saved:store.list()) {
            if (saved.number==0) continue;
            Playlist preset=LocalWallpapers.playable(app,saved);
            List<Entry> available=WallpaperPlaylistStore.available(preset.entries);
            if (!available.isEmpty()) result.add(new Channel(saved.number,preset,available));
        }
        SharedPreferences p=prefs(app);
        for(Channel row:result) row.intervalSeconds=PlaylistStart.timing(p,row.id,row.intervalSeconds);
        result.sort(java.util.Comparator.comparingInt(c->c.number));
        return result;
    }

    /** A manual queue still accepts manual steps. A fixed wallpaper has no next item. */
    static Playlist fixedSource(Context app, String path) {
        if (FixedWallpaper.active(app)) return null;
        WallpaperPlaylistStore store = new WallpaperPlaylistStore(app);
        String id = prefs(app).getString(LAST_FIXED, "");
        if (!id.isEmpty()) {
            Playlist last = store.playable(id);
            if (last != null) for (Entry e : last.entries) if (e.path.equals(path)) return last;
        }
        return source(app,ALL);
    }

    static Playlist source(Context app,String id) {
        if (!builtin(id)) return null;
        File folder=WallpaperSubscription.directory(app);
        if (folder == null) return null;
        Map<String,Entry> entries = new LinkedHashMap<>();
        for (WallpaperWorks.Work w:WallpaperSubscription.works(app,true)) {
            WallpaperFeed.Item item=w.selected;
            try {
                String path=item.local(folder).getAbsolutePath();
                entries.putIfAbsent(path,new Entry(path,item.label(),item.video()));
            } catch (Exception ignored) { }
        }
        return entries.isEmpty()?null:options(app,id,"全部",new ArrayList<>(entries.values()));
    }

    static Playlist options(Context app,String id,String name,List<Entry> entries) {
        int seconds=WallpaperSubscription.prefs(app).getInt("seconds",WallpaperPlaylistStore.DEFAULT_INTERVAL_SECONDS);
        SharedPreferences library=prefs(app);
        return new Playlist(id,name,entries,library.getInt("slot_seconds:"+id,seconds),
                library.getBoolean("slot_shuffle:"+id,false));
    }
}
