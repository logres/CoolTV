package com.gathin.tvhome;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.Set;

/** Named mixed-media wallpaper queues. Existing library favorites remain untouched. */
final class WallpaperPlaylistStore {
    // Editors and the quick sheet use different store instances. Serialize read-modify-write.
    static final Object PRESET_WRITES=new Object();
    static final String LIST_KEY = "playlists_json";
    static final String ACTIVE_KEY = "active_playlist";
    static final int DEFAULT_INTERVAL_SECONDS = 300;
    static final int[] INTERVAL_OPTIONS_SECONDS = {15, 60, 300, 1800};

    static final class Entry {
        final String path;
        final String title;
        final boolean video;

        Entry(String path, String title, boolean video) {
            this.path = path == null ? "" : path;
            this.title = title == null ? "" : title;
            this.video = video;
        }

        boolean available() {
            File file = new File(path);
            if (!file.isAbsolute()) return false;
            try {
                BasicFileAttributes info = Files.readAttributes(file.toPath(), BasicFileAttributes.class);
                return info.isRegularFile() && info.size() > 0;
            } catch (IOException | InvalidPathException | SecurityException missing) {
                return false;
            }
        }

    }

    static final class Playlist {
        final String id;
        final String name;
        final List<Entry> entries;
        final int intervalSeconds;
        final int number;  // 1..5 are user presets. 0 has no numbered position.
        final boolean random;

        Playlist(String id, String name, List<Entry> entries, int intervalSeconds, boolean random) {
            this(id, name, entries, intervalSeconds, random, 0);
        }

        private Playlist(String id, String name, List<Entry> entries, int intervalSeconds, boolean random,
                         int number) {
            this.number = number >= 1 && number <= PosterSlots.COUNT ? number : 0;
            this.id = id;
            this.name = name;
            this.entries = Collections.unmodifiableList(new ArrayList<>(entries));
            this.intervalSeconds = validInterval(intervalSeconds) ? intervalSeconds : DEFAULT_INTERVAL_SECONDS;
            this.random = random;
        }

        Playlist numbered(int value) {
            return new Playlist(id, name, entries, intervalSeconds, random, value);
        }

        Playlist withEntries(List<Entry> values) {
            return new Playlist(id, name, values, intervalSeconds, random, number);
        }

        Playlist remove(int index) {
            if (index < 0 || index >= entries.size()) return this;
            List<Entry> next = new ArrayList<>(entries);
            next.remove(index);
            return withEntries(next);
        }

        Playlist move(int from, int to) {
            if (from == to || from < 0 || to < 0 || from >= entries.size() || to >= entries.size()) return this;
            List<Entry> next = new ArrayList<>(entries);
            next.add(to, next.remove(from));
            return withEntries(next);
        }

        Playlist withOptions(String title, int interval, boolean shuffle) {
            return new Playlist(id, title, entries, interval, shuffle, number);
        }

        // The remote follows the displayed order, even when automatic playback shuffles.
        Entry adjacent(String path, int step, Set<String> failed) {
            List<Entry> pool = entries;
            int origin = step > 0 ? -1 : 0;
            for (int i = 0; i < pool.size(); i++) {
                if (pool.get(i).path.equals(path)) { origin = i; break; }
            }
            return scan(origin, Integer.signum(step), failed);
        }

        private Entry scan(int origin, int direction, Set<String> failed) {
            for (int n = 1; n <= entries.size(); n++) {
                Entry next = entries.get(Math.floorMod(origin + n * direction, entries.size()));
                if (!failed.contains(next.path) && next.available()) return next;
            }
            return null;
        }

        Entry pick(int previousIndex, Set<String> failed, Random rng) {
            Entry previous = previousIndex >= 0 && previousIndex < entries.size() ? entries.get(previousIndex) : null;
            if (!random) {
                // A vanished or failed anchor used to be absent from the filtered pool.
                // In that case restart at the first playable entry, even if the old index was nonzero.
                int origin = previous != null && !failed.contains(previous.path) && previous.available()
                        ? entries.indexOf(previous) : -1;
                return scan(origin, 1, failed);
            }
            // Keep the full candidate order and the same number of random draws.
            List<Entry> pool = new ArrayList<>(entries.size());
            for (Entry item : entries) if (!failed.contains(item.path) && item.available()) pool.add(item);
            if (pool.isEmpty()) return null;
            return pool.get(nextIndex(pool.size(), pool.indexOf(previous), true, rng));
        }

    }

    private final SharedPreferences preferences;
    private final Context app;
    // Only parsed, immutable membership is reused. Disk state and local exclusions stay live.
    private String parsedJson;
    private List<Playlist> parsed;

    WallpaperPlaylistStore(Context context) {
        app = context.getApplicationContext();
        preferences = PosterSlots.prefs(app);
    }

    synchronized List<Playlist> list() {
        String json = preferences.getString(LIST_KEY, "[]");
        if (parsed == null || !json.equals(parsedJson)) {
            parsed = Collections.unmodifiableList(readJson(json));
            parsedJson = json;
        }
        return parsed;
    }

    static List<Playlist> readJson(String json) {
        List<Playlist> result = new ArrayList<>();
        try {
            JSONArray array = new JSONArray(json);
            for (int i = 0; i < array.length(); i++) {
                JSONObject object = array.optJSONObject(i);
                if (object == null) continue;
                String id = object.optString("id", "");
                if (id.isEmpty()) continue;
                List<Entry> entries = new ArrayList<>();
                JSONArray items = object.optJSONArray("entries");
                if (items != null) for (int j = 0; j < items.length(); j++) {
                    JSONObject item = items.optJSONObject(j);
                    if (item == null) continue;
                    String path = item.optString("path", "");
                    if (!path.isEmpty()) entries.add(new Entry(path, item.optString("title", ""),
                            item.optBoolean("video", false)));
                }
                result.add(new Playlist(id, object.optString("name", ""), entries,
                        object.optInt("intervalSeconds", DEFAULT_INTERVAL_SECONDS), object.optBoolean("random", false),
                        object.optInt("number",0)));
            }
        } catch (JSONException ignored) {
            // Damaged queue metadata must not prevent Home from starting.
        }
        return result;
    }

    synchronized Playlist get(String id) {
        if (id == null || id.isEmpty()) return null;
        if (PosterSlots.builtin(id)) return PosterSlots.source(app,id);
        for (Playlist playlist : list()) if (playlist.id.equals(id)) return playlist;
        return null;
    }

    // The fixed slot suspends playback without overwriting the old timer switch.
    String resumeId() { return preferences.getString(ACTIVE_KEY,""); }
    String activeId() { return FixedWallpaper.active(app) ? "" : resumeId(); }

    String playbackSource() {
        return FixedWallpaper.active(app)?FixedWallpaper.ID:PlaylistStart.source(preferences);
    }

    /** Commit exactly one version to the owning source without changing its playback mode. */
    Playlist useVersion(String source,File from,WallpaperVersions options,Entry next) throws IOException {
        synchronized(PRESET_WRITES) {
            if(!source.equals(playbackSource())) throw new IOException("Playback source changed");
            WallpaperVersions live=WallpaperSubscription.versions(app,from);
            int old=options.index(from.getAbsolutePath()),pick=options.index(next.path);
            int start=live==null?-1:live.index(from.getAbsolutePath()),end=live==null?-1:live.index(next.path);
            if(old<0 || pick<0 || start<0 || end<0 || !options.at(old).same(live.at(start))
                    || !options.at(pick).same(live.at(end))) throw new IOException("Version changed");
            WallpaperFeed.Item target=live.at(end);
            if(FixedWallpaper.ID.equals(source)) {
                if(!FixedWallpaper.path(app).equals(from.getAbsolutePath())) throw new IOException("Fixed version changed");
                FixedWallpaper.replace(app,target,from.getAbsolutePath());
                return null;
            }
            Playlist original=get(source);
            if(original==null) throw new IOException("Missing playlist");
            List<Entry> entries=new ArrayList<>(original.entries);
            if(!live.replace(entries,from.getAbsolutePath(),next.path)) throw new IOException("Playlist changed");
            Playlist updated=original.withEntries(entries);
            SharedPreferences.Editor edit=preferences.edit();
            if(PosterSlots.builtin(source)) {
                edit.putString(target.preferenceKey(),target.variantId());
            } else {
                List<Playlist> saved=new ArrayList<>(list());
                int index=saved.indexOf(original);
                if(index<0) throw new IOException("Preset changed");
                saved.set(index,updated);
                edit.putString(LIST_KEY,toJson(saved));
            }
            boolean manual=activeId().isEmpty();
            if(manual) PosterSlots.stagePin(app,edit,new File(next.path),next.video,next.title,null,source);
            if(!edit.commit()) throw new IOException("Version not saved");
            return manual?null:LocalWallpapers.playable(app,updated);
        }
    }

    /** Update playback options without starting or stopping the preset. */
    Playlist setOptions(String id,int seconds,boolean shuffle,File showing) {
        synchronized(PRESET_WRITES) { return writeOptions(id,seconds,shuffle,showing); }
    }

    private Playlist writeOptions(String id,int timing,boolean shuffle,File showing) {
        if ((timing!=0 && !validInterval(timing)) || id==null || id.isEmpty()) return null;
        Playlist original=get(id);
        if (original==null) return null;
        int seconds=timing==0 ? original.intervalSeconds : timing;
        Playlist result=original.withOptions(original.name,seconds,shuffle);
        SharedPreferences.Editor edit=preferences.edit();
        if (PosterSlots.builtin(id)) {
            edit.putInt("slot_seconds:"+id,seconds).putBoolean("slot_shuffle:"+id,shuffle);
        } else {
            List<Playlist> all=new ArrayList<>(list());
            int pos=0;
            while(pos<all.size() && !all.get(pos).id.equals(id)) pos++;
            if(pos>=all.size()) return null;
            all.set(pos,result);
            edit.putString(LIST_KEY,toJson(all));
        }
        if(!PlaylistStart.stage(app,edit,id,timing,showing)) return null;
        return edit.commit()?LocalWallpapers.playable(app,result):null;
    }

    private static boolean containsAvailable(Playlist team, String requiredPath) {
        if (team == null) return false;
        for (Entry entry : team.entries) {
            if (requiredPath != null && !requiredPath.equals(entry.path)) continue;
            if (entry.available()) return true;
            if (requiredPath != null) return false;
        }
        return false;
    }

    synchronized boolean eligible(String id, String path) {
        return path != null && containsAvailable(playable(id), path);
    }

    // Null path starts the timer on the current picture. An explicit selection must still exist.
    synchronized Playlist activate(String id, String requiredPath) {
        Playlist team = playable(id);
        if (!containsAvailable(team, requiredPath)) return null;
        if (id.equals(activeId())) return team;
        SharedPreferences.Editor edit=preferences.edit().putString(ACTIVE_KEY,id).putBoolean(PlaylistStart.modeKey(id),false);
        FixedWallpaper.leave(edit);
        return edit.commit()?team:null;
    }

    synchronized Playlist playable(String id) {
        return LocalWallpapers.playable(app,get(id));
    }

    synchronized Playlist getActive() {
        return playable(activeId());
    }

    static String toJson(List<Playlist> playlists) {
        JSONArray array = new JSONArray();
        for (Playlist playlist : playlists) {
            JSONObject object = new JSONObject();
            JSONArray entries = new JSONArray();
            try {
                object.put("id", playlist.id).put("name", playlist.name)
                        .put("intervalSeconds", playlist.intervalSeconds).put("random", playlist.random);
                if (playlist.number > 0) object.put("number", playlist.number);
                for (Entry entry : playlist.entries) {
                    JSONObject item = new JSONObject();
                    item.put("path", entry.path).put("title", entry.title).put("video", entry.video);
                    entries.put(item);
                }
                object.put("entries", entries);
                array.put(object);
            } catch (JSONException ignored) {
                // org.json accepts these primitive values; skip malformed records defensively.
            }
        }
        return array.toString();
    }

    static boolean validInterval(int seconds) {
        for (int option : INTERVAL_OPTIONS_SECONDS) if (option == seconds) return true;
        return false;
    }

    static List<Entry> available(List<Entry> entries) {
        List<Entry> result = new ArrayList<>();
        for (Entry entry : entries) if (entry.available()) result.add(entry);
        return result;
    }

    static int nextIndex(int count, int previous, boolean random, Random rng) {
        if (count <= 0) return -1;
        if (count == 1) return 0;
        if (!random) return previous < 0 || previous >= count ? 0 : (previous + 1) % count;
        if (previous < 0 || previous >= count) return rng.nextInt(count);
        int choice = rng.nextInt(count - 1);
        return choice >= previous ? choice + 1 : choice;
    }
}
