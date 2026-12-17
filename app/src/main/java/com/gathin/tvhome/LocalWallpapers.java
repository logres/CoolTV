package com.gathin.tvhome;

import android.content.Context;
import android.content.SharedPreferences;
import com.gathin.tvhome.WallpaperPlaylistStore.Entry;
import com.gathin.tvhome.WallpaperPlaylistStore.Playlist;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Local, reversible exclusions. Neither the OSS catalog nor saved team membership is rewritten. */
final class LocalWallpapers {
    static final String CURRENT = "current_wallpaper_path";
    static final String CHANGED = "gallery_visibility_changed";
    static final String KEY = "removed_variants_v1";

    private LocalWallpapers() {}

    static String id(WallpaperFeed.Item item) {
        return item.workId() + "/" + item.variantId();
    }

    static Set<String> removed(Context context) {
        return WallpaperSubscription.prefs(context).getStringSet(KEY,Collections.emptySet());
    }

    static Playlist playable(Context context, Playlist source) {
        if (source==null || PosterSlots.builtin(source.id))
            return source;
        Set<String> excluded=removed(context);
        if (excluded.isEmpty()) return source;
        List<Entry> visible=new ArrayList<>();
        for (Entry entry:source.entries) {
            WallpaperFeed.Item item=WallpaperSubscription.localItem(context,new File(entry.path));
            if (item==null || !excluded.contains(id(item))) visible.add(entry);
        }
        return visible.size()==source.entries.size() ? source : source.withEntries(visible);
    }

    static final class Impact {
        final WallpaperFeed.Item item;
        final String path;
        final boolean current, pause, fixed;
        final String groups;
        final int remaining;
        private final String catalog, teams, active;
        private final Set<String> hidden;
        private final boolean restoring;

        Impact(Context c, WallpaperFeed.Item item, String currentPath, boolean restoring) throws Exception {
            this.item=item;
            this.restoring=restoring;
            File folder=WallpaperSubscription.directory(c);
            if (folder==null) throw new IOException();
            File file=item.local(folder);
            path=file.getAbsolutePath();
            current=path.equals(currentPath);
            fixed=path.equals(FixedWallpaper.path(c));
            SharedPreferences p=WallpaperSubscription.prefs(c);
            catalog=p.getString("index","[]");
            hidden=new HashSet<>(removed(c));
            WallpaperFeed.Item live=WallpaperSubscription.localItem(c,file);
            if (live==null || !live.subscribed || !item.same(live) || hidden.contains(id(item))!=restoring)
                throw new IOException();
            WallpaperPlaylistStore store=new WallpaperPlaylistStore(c);
            teams=PosterSlots.prefs(c).getString(WallpaperPlaylistStore.LIST_KEY,"[]");
            active=store.activeId();
            if (restoring) { remaining=0; groups=""; pause=false; return; }

            Set<String> next=new HashSet<>(hidden);
            next.add(id(item));
            List<WallpaperWorks.Work> projected=WallpaperSubscription.visibleWorks(c,next,false);
            int other=0;
            for (WallpaperWorks.Work work : projected) if (work.id.equals(item.workId())) other=work.variants.size();
            remaining=other;
            List<String> affected=new ArrayList<>();
            for (PosterSlots.Channel group:PosterSlots.channels(c)) {
                if (group.number>0 && group.locate(path)) affected.add(PosterSlots.number(group.number));
            }
            groups=android.text.TextUtils.join("、",affected);
            Playlist running=store.getActive();
            boolean contains=false, empty=true;
            if (running!=null) {
                for (Entry e:running.entries) {
                    if (e.path.equals(path)) contains=true;
                    else if (new File(e.path).isFile()) empty=false;
                }
                if (contains && empty && PosterSlots.builtin(active))
                    empty=projected.isEmpty();
            }
            pause=contains && empty;
        }

        String summary() {
            List<String> lines=new ArrayList<>();
            if (!groups.isEmpty()) lines.add("影响预设  "+groups);
            if (remaining>0) lines.add("同一作品还保留 "+remaining+" 个版本");
            if (pause) lines.add("当前预设将为空，轮换暂停");
            else if (current && !fixed) lines.add("正在使用，换图后生效");
            if(fixed) lines.add("固定槽位仍保留这一版");
            lines.add("可在「已移除」恢复，云端保留");
            return android.text.TextUtils.join("\n",lines);
        }

        void commit(Context c) throws IOException {
            SharedPreferences p=WallpaperSubscription.prefs(c);
            if (!catalog.equals(p.getString("index","[]")) || !hidden.equals(removed(c))
                    || !teams.equals(PosterSlots.prefs(c).getString(WallpaperPlaylistStore.LIST_KEY,"[]"))
                    || !active.equals(new WallpaperPlaylistStore(c).activeId())
                    || !item.matchesLocal(new File(path))) throw new IOException();
            Set<String> next=new HashSet<>(hidden);
            if (restoring) next.remove(id(item));
            else next.add(id(item));
            if (pause) PosterSlots.pin(c,new File(path),item.video(),item.label(),item,active);
            if (!p.edit().putStringSet(KEY,next).commit()) throw new IOException();
        }
    }
}
