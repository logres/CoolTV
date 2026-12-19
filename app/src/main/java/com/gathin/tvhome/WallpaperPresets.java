package com.gathin.tvhome;

import android.content.Context;
import android.content.SharedPreferences;
import com.gathin.tvhome.WallpaperPlaylistStore.Entry;
import com.gathin.tvhome.WallpaperPlaylistStore.Playlist;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** A preset owns its number, ordered entries and playback settings. The live catalog is read-only. */
final class WallpaperPresets {
    private final Playlist[] numbered=new Playlist[PosterSlots.COUNT];
    private final List<Playlist> stored;
    private final String original, catalog;
    private final SharedPreferences preferences;
    private final java.util.Set<String> excluded;
    private final Playlist empty = new Playlist("","空白",Collections.emptyList(),
            WallpaperPlaylistStore.DEFAULT_INTERVAL_SECONDS,false);
    final List<Entry> all;
    final Map<String,WallpaperFeed.Item> metadata=new LinkedHashMap<>();
    final Map<String,WallpaperVersions> versions=new java.util.HashMap<>();

    WallpaperPresets(Context context) {
        Context app=context.getApplicationContext();
        preferences=PosterSlots.prefs(app);
        original=preferences.getString(WallpaperPlaylistStore.LIST_KEY,"[]");
        catalog=WallpaperSubscription.prefs(app).getString("index","[]");
        excluded=new java.util.HashSet<>(LocalWallpapers.removed(app));
        stored=WallpaperPlaylistStore.readJson(original);
        Playlist live=PosterSlots.source(app,PosterSlots.ALL);
        all=live==null ? Collections.emptyList():live.entries;
        for(Entry e:all) remember(app,e);
        for(Playlist saved:stored) {
            Playlist visible=LocalWallpapers.playable(app,saved);
            visible=visible.withEntries(WallpaperPlaylistStore.available(visible.entries));
            for(Entry e:visible.entries) remember(app,e);
            if(saved.number>0) numbered[saved.number-1]=visible;
        }
    }

    // A successful write advances just this slot. Keep the same catalog snapshot
    // and conflict checks, without rescanning media or accepting unrelated changes.
    private WallpaperPresets(WallpaperPresets base,List<Playlist> next,String json,Playlist visible) {
        preferences=base.preferences;
        catalog=base.catalog;
        excluded=base.excluded;
        original=json;
        stored=next;
        all=base.all;
        metadata.putAll(base.metadata);
        versions.putAll(base.versions);
        System.arraycopy(base.numbered,0,numbered,0,numbered.length);
        numbered[visible.number-1]=visible;
    }

    private void remember(Context app,Entry e) {
        if(metadata.containsKey(e.path)) return;
        File file=new File(e.path);
        WallpaperVersions group=WallpaperSubscription.versions(app,file);
        if(group==null) metadata.put(e.path,WallpaperSubscription.localItem(app,file));
        else for(int i=0;i<group.size();i++) {
            String path=group.entry(i).path;
            versions.put(path,group);
            metadata.put(path,group.at(i));
        }
    }

    int workIndex(List<Entry> list,String path) {
        WallpaperVersions group=versions.get(path);
        return group==null?indexOf(list,path):group.position(list);
    }

    String series(Entry e) {
        WallpaperFeed.Item art=metadata.get(e.path);
        if(art==null || art.collection.trim().isEmpty()) return "其他";
        return art.collection;
    }

    Playlist at(int index) { return numbered[index]==null ? empty:numbered[index]; }

    Playlist findById(String id) {
        for(Playlist p:numbered) if(p!=null && p.id.equals(id)) return p;
        return null;
    }

    static int find(List<Entry> entries,String path) {
        return Math.max(0,indexOf(entries,path));
    }

    static int indexOf(List<Entry> entries,String path) {
        if (path!=null) for (int i=0;i<entries.size();i++) if (entries.get(i).path.equals(path)) return i;
        return -1;
    }

    static String brief(String name) {
        if(automatic(name)) return "自选壁纸";
        return name;
    }

    private static boolean automatic(String name) {
        return name.isEmpty() || name.matches("自选 [0-9]+( [0-9]+)?");
    }

    final class Draft {
        final int slot;
        final Playlist source;
        // No holes in this list. A removed entry remembers its position for undo.
        final List<Entry> slots=new ArrayList<>();
        private final java.util.Set<String> paths=new java.util.HashSet<>();
        private final Map<String,Integer> removed=new java.util.HashMap<>();
        private Entry undo;
        private final String initialName;
        private String name;
        int seconds;
        boolean shuffle;

        Draft(int slot) {
            this.slot=slot;
            source=at(slot);
            name=initialName=source.id.isEmpty()?defaultName():source.name;
            for(Entry entry:source.entries) if(member(entry)==null && paths.add(entry.path)) slots.add(entry);
            seconds=PlaylistStart.timing(preferences,source.id,source.intervalSeconds);
            shuffle=source.random;
        }

        private String defaultName() { return "自选 "+PosterSlots.number(slot+1); }
        String editableName() { return automatic(name)?"":name; }
        String displayName() { return brief(name); }

        void rename(String input) {
            String clean=input.replaceAll("[\\p{Z}\\p{Cc}]+"," ").trim();
            name=clean.isEmpty()?(automatic(initialName)?initialName:defaultName()):clean;
        }

        boolean contains(String path) { return paths.contains(path); }
        boolean last(String path) { return count()==1 && contains(path); }

        Entry member(Entry e) {
            if(contains(e.path)) return e;
            WallpaperVersions group=versions.get(e.path);
            if(group!=null) for(int i=0;i<group.size();i++)
                if(contains(group.entry(i).path)) return group.entry(i);
            return null;
        }

        // Replacing a member is one edit and one save, never a transient empty preset.
        void choose(Entry next) {
            Entry current=member(next);
            if(undo!=null && (undo.path.equals(next.path) || (versions.containsKey(next.path)
                    && versions.get(next.path).index(undo.path)>=0))) undo=null;
            if(current==null) {
                int index=removed.getOrDefault(next.path,slots.size());
                removed.remove(next.path);
                paths.add(next.path);
                slots.add(Math.min(index,slots.size()),original(next));
                return;
            }
            if(current.path.equals(next.path)) return;
            WallpaperVersions group=versions.get(next.path);
            if(group==null || !group.replace(slots,current.path,next.path)) return;
            paths.remove(current.path);
            paths.add(next.path);
            removed.remove(next.path);
        }

        int count() { return paths.size(); }

        boolean canUndo() { return undo!=null; }

        Entry restore() {
            Entry e=undo;
            if(e!=null) choose(e);
            return e;
        }

        private Entry original(Entry entry) {
            for (Entry previous:source.entries) if (previous.path.equals(entry.path)) return previous;
            return entry;
        }

        void toggle(Entry entry) {
            if(paths.remove(entry.path)) {
                int at=indexOf(slots,entry.path);
                removed.put(entry.path,at);
                undo=slots.remove(at);
            } else choose(entry);
        }

        void batch(List<Entry> visible,boolean add) {
            removed.clear();
            undo=null;
            if(add) {
                java.util.Set<String> existing=new java.util.HashSet<>();
                for(Entry e:slots) existing.add(e.path);
                for(Entry e:visible) {
                    if(member(e)!=null) continue;
                    paths.add(e.path);
                    if(existing.add(e.path)) slots.add(original(e));
                }
            } else {
                for(Entry e:visible) {
                    Entry selected=member(e);
                    if(selected!=null) paths.remove(selected.path);
                }
                slots.removeIf(e->!paths.contains(e.path));
            }
        }

        void move(int from,int to) {
            if(from==to || from<0 || to<0 || from>=slots.size() || to>=slots.size()) return;
            slots.add(to,slots.remove(from));
        }

        Change snapshot() { return new Change(this); }
    }

    // Entries are immutable. A worker must never read the live grid, especially
    // during a drag or an immediate remove / restore pair.
    static final class Change {
        final int slot,seconds;
        final boolean shuffle;
        final String name;
        final List<Entry> members;

        private Change(Draft draft) {
            slot=draft.slot;
            seconds=draft.seconds;
            shuffle=draft.shuffle;
            name=draft.name;
            members=Collections.unmodifiableList(new ArrayList<>(draft.slots));
        }

        private boolean sameEntries(Playlist source) {
            if(members.size()!=source.entries.size()) return false;
            for(int i=0;i<members.size();i++)
                if(!members.get(i).path.equals(source.entries.get(i).path)) return false;
            return true;
        }
    }

    WallpaperPresets save(Context c,File showing,Change change) {
        synchronized(WallpaperPlaylistStore.PRESET_WRITES) {
            return write(c,showing,change);
        }
    }

    private WallpaperPresets write(Context c,File showing,Change change) {
        SharedPreferences p=preferences;
        if (!original.equals(p.getString(WallpaperPlaylistStore.LIST_KEY,"[]"))
                || !catalog.equals(WallpaperSubscription.prefs(c).getString("index","[]"))
                || !excluded.equals(LocalWallpapers.removed(c))) return null;
        Playlist source=at(change.slot);
        boolean same=change.sameEntries(source);
        boolean options=change.shuffle!=source.random ||
                change.seconds!=PlaylistStart.timing(p,source.id,source.intervalSeconds);
        String name=source.id.isEmpty()?"自选 "+PosterSlots.number(change.slot+1):source.name;
        if(same && !options && change.name.equals(name)) return this;
        if(!same) for(Entry item:change.members) if(!item.available()) return null;

        SharedPreferences.Editor edit=p.edit();
        List<Playlist> next=new ArrayList<>(stored);
        int duration=change.seconds==0?source.intervalSeconds:change.seconds;
        Playlist updated;
        if(source.id.isEmpty()) {
            String id=UUID.randomUUID().toString();
            updated=new Playlist(id,change.name,change.members,duration,change.shuffle).numbered(change.slot+1);
            next.add(updated);
            edit.putBoolean(PlaylistStart.modeKey(id),change.seconds==0);
        } else {
            int at=0;
            while(at<next.size() && !next.get(at).id.equals(source.id)) at++;
            if(at==next.size()) return null;
            Playlist previous=next.get(at);
            updated=previous.withOptions(change.name,duration,change.shuffle);
            if(!same) {
                // Temporarily unavailable files keep their positions.
                List<Entry> members=new ArrayList<>(change.members);
                java.util.Set<String> visible=new java.util.HashSet<>();
                for(Entry e:source.entries) visible.add(e.path);
                for(int i=0;i<previous.entries.size();i++) {
                    Entry e=previous.entries.get(i);
                    if(!visible.contains(e.path)) members.add(Math.min(i,members.size()),e);
                }
                updated=updated.withEntries(members);
            }
            // Emptying the selection keeps the preset's identity, label and timing.
            // An empty preset is never offered as a playback source.
            next.set(at,updated);
            if(!same && change.members.isEmpty()) {
                edit.putBoolean(PlaylistStart.modeKey(source.id),change.seconds==0);
                if(!retire(c,edit,source.id,showing)) return null;
            } else {
                if(options && !PlaylistStart.stage(c,edit,source.id,change.seconds,showing)) return null;
                // A manual queue also stores the visible path separately from its ordered members.
                if(showing!=null && change.seconds==0 && !FixedWallpaper.active(c)
                        && source.id.equals(PlaylistStart.source(p)) && versions.containsKey(showing.getPath())) {
                    // Autosaves advance independently of the still-visible wallpaper under the editor.
                    int before=workIndex(source.entries,showing.getPath());
                    int atVersion=workIndex(change.members,showing.getPath());
                    if(before>=0 && atVersion>=0 && (!source.entries.get(before).path.equals(change.members.get(atVersion).path)
                            || (options && !showing.getPath().equals(change.members.get(atVersion).path)))) {
                        Entry nextVersion=change.members.get(atVersion);
                        try {
                            PosterSlots.stagePin(c,edit,new File(nextVersion.path),nextVersion.video,
                                    nextVersion.title,null,source.id);
                        } catch(IOException e) { return null; }
                    }
                }
            }
        }
        String json=WallpaperPlaylistStore.toJson(next);
        if(!edit.putString(WallpaperPlaylistStore.LIST_KEY,json).commit()) return null;
        return new WallpaperPresets(this,next,json,updated.withEntries(change.members));
    }

    private boolean retire(Context c,SharedPreferences.Editor edit,String id,File showing) {
        if(id.equals(preferences.getString(WallpaperPlaylistStore.ACTIVE_KEY,""))) {
            if(FixedWallpaper.active(c)) {
                edit.remove(WallpaperPlaylistStore.ACTIVE_KEY);
            } else {
                if(showing==null) return false;
                WallpaperFeed.Item live=WallpaperSubscription.localItem(c,showing);
                boolean video=live!=null ? live.video():showing.getName().toLowerCase(java.util.Locale.ROOT).endsWith(".mp4");
                try {
                    PosterSlots.stagePin(c,edit,showing,video,live==null?showing.getName():live.label(),
                            live!=null && live.subscribed?live:null,PosterSlots.ALL);
                } catch(IOException e) { return false; }
            }
        }
        if(id.equals(preferences.getString(PosterSlots.LAST_FIXED,"")))
            edit.putString(PosterSlots.LAST_FIXED,PosterSlots.ALL);
        return true;
    }
}
