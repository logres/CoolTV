package com.gathin.tvhome;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.File;
import java.io.IOException;

/** Zero means manual in the UI. The last valid duration stays in the playlist. */
enum PlaylistStart {
    ROTATE, STILL;

    static PlaylistStart forSelection(String activeId) {
        return activeId == null || activeId.isEmpty() ? STILL : ROTATE;
    }

    static String modeKey(String id) { return "slot_manual:"+id; }

    static String source(SharedPreferences p) {
        String active=p.getString(WallpaperPlaylistStore.ACTIVE_KEY,"");
        if (!active.isEmpty()) return active;
        String last=p.getString(PosterSlots.LAST_FIXED,"");
        return last.isEmpty() ? PosterSlots.ALL : last;
    }

    static int timing(SharedPreferences p,String id,int duration) {
        if(id.isEmpty()) return duration;
        // Existing 4.21 users have an active timer ID, or a manual selection and no active timer.
        String active=p.getString(WallpaperPlaylistStore.ACTIVE_KEY,"");
        boolean manual=forSelection(active)==STILL && id.equals(source(p));
        return p.getBoolean(modeKey(id),manual) ? 0 : duration;
    }

    static boolean stage(Context app, SharedPreferences.Editor edit, String id, int timing, File showing) {
        SharedPreferences p=PosterSlots.prefs(app);
        boolean manual=timing==0;
        edit.putBoolean(modeKey(id),manual);
        // Changing the cadence of an inactive group never selects it or dislodges a fixed item.
        if(FixedWallpaper.active(app) || !id.equals(source(p))) return true;
        boolean wasManual=p.getString(WallpaperPlaylistStore.ACTIVE_KEY,"").isEmpty();
        if(manual==wasManual) return true;
        if(!manual) {
            edit.putString(WallpaperPlaylistStore.ACTIVE_KEY,id);
            return true;
        }
        if(showing==null) return false;
        WallpaperFeed.Item item=WallpaperSubscription.localItem(app,showing);
        boolean video=item!=null ? item.video() : showing.getName().toLowerCase(java.util.Locale.ROOT).endsWith(".mp4");
        try {
            PosterSlots.stagePin(app,edit,showing,video,item==null?showing.getName():item.label(),
                    item!=null && item.subscribed ? item : null,id);
            return true;
        } catch(IOException unavailable) { return false; }
    }
}
