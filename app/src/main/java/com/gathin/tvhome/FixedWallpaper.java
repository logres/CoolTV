package com.gathin.tvhome;

import android.content.Context;
import android.content.SharedPreferences;
import com.gathin.tvhome.WallpaperPlaylistStore.Entry;
import java.io.File;
import java.io.IOException;

/** One independent local slot. Neither membership nor version choices of a preset are modified. */
final class FixedWallpaper {
    static final String ID="poster:fixed";
    static final int PAGE=-3; // -1 and -2 are reserved for navigation without a preferred row.
    static final String RESULT="fixed_wallpaper_selected";
    private static final String ACTIVE="fixed_slot_active", FILE="fixed_slot_file",
            VIDEO="fixed_slot_video", TITLE="fixed_slot_title", WORK="fixed_slot_work",
            VARIANT="fixed_slot_variant", SIZE="fixed_slot_size", PREVIOUS="fixed_slot_return_path";
    private FixedWallpaper() {}

    static boolean active(Context c) { return PosterSlots.prefs(c).getBoolean(ACTIVE,false); }

    static void leave(SharedPreferences.Editor edit) { edit.remove(ACTIVE).remove(PREVIOUS); }

    static String path(Context c) { return PosterSlots.prefs(c).getString(FILE,""); }

    static String previous(Context c) { return PosterSlots.prefs(c).getString(PREVIOUS,null); }

    // Keep the exact local media available even if the server later stops advertising that version.
    static Entry saved(Context c) {
        SharedPreferences p=PosterSlots.prefs(c);
        String path=p.getString(FILE,"");
        if(path.isEmpty()) return null;
        File f=new File(path);
        if(!f.isAbsolute() || !f.isFile() || f.length()<=0 || f.length()!=p.getLong(SIZE,-1)) return null;
        Entry result=new Entry(path,p.getString(TITLE,f.getName()),p.getBoolean(VIDEO,false));
        WallpaperFeed.Item art=WallpaperSubscription.localItem(c,f);
        if(art!=null && (!art.workId().equals(p.getString(WORK,"")) ||
                !art.variantId().equals(p.getString(VARIANT,"")) || art.video()!=result.video)) return null;
        return result;
    }

    static Entry onStart(Context c) {
        if(!active(c)) return null;
        Entry pinned=saved(c);
        if(pinned==null) {
            // A missing file must not suppress the prior working configuration.
            SharedPreferences.Editor edit=PosterSlots.prefs(c).edit();
            leave(edit);
            edit.apply();
        }
        return pinned;
    }

    private static SharedPreferences.Editor begin(Context c,String previousPath) {
        SharedPreferences p=PosterSlots.prefs(c);
        SharedPreferences.Editor edit=p.edit().putBoolean(ACTIVE,true);
        // Replacing the pin or auditioning a different version never overwrites the return cursor.
        if(!p.getBoolean(ACTIVE,false)) edit.putString(PREVIOUS,previousPath);
        return edit;
    }

    static void activate(Context c,String expectedPath,File previous) throws IOException {
        Entry entry=saved(c);
        if(entry==null || !entry.path.equals(expectedPath)) throw new IOException("Pin changed");
        if(active(c)) return;
        if(!begin(c,previous==null?null:previous.getAbsolutePath()).commit()) throw new IOException("Pin not saved");
    }

    static boolean redirect(SharedPreferences p,SharedPreferences.Editor edit,
                            java.util.Map<String,WallpaperReplacements.Change> replacements) {
        WallpaperReplacements.Change pin=replacements.get(p.getString(FILE,""));
        WallpaperReplacements.Change cursor=replacements.get(p.getString(PREVIOUS,""));
        if(cursor!=null) edit.putString(PREVIOUS,cursor.target.path);
        if(pin==null || !pin.from.workId().equals(p.getString(WORK,""))
                || !pin.from.variantId().equals(p.getString(VARIANT,""))) return cursor!=null;
        edit.putString(FILE,pin.target.path).putString(TITLE,pin.target.title)
                .putString(VARIANT,pin.to.variantId()).putLong(SIZE,pin.to.size);
        return true;
    }

    static void replace(Context c,WallpaperFeed.Item target,String previousPath) throws IOException {
        if(target==null) throw new IOException("Missing media");
        File folder=WallpaperSubscription.directory(c);
        if(folder==null) throw new IOException("Storage unavailable");
        File file;
        try { file=target.local(folder); }
        catch(Exception e) { throw new IOException(e); }
        WallpaperFeed.Item live=WallpaperSubscription.localItem(c,file);
        if(!target.same(live) || !live.subscribed || !live.matchesLocal(file)
                || LocalWallpapers.removed(c).contains(LocalWallpapers.id(live))) throw new IOException("Media changed");
        if(!begin(c,previousPath).putString(FILE,file.getAbsolutePath()).putBoolean(VIDEO,live.video())
                .putString(TITLE,live.label()).putString(WORK,live.workId()).putString(VARIANT,live.variantId())
                .putLong(SIZE,live.size).commit()) throw new IOException("Pin not saved");
    }
}
