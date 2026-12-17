package com.gathin.tvhome;

import org.json.JSONObject;

import java.io.File;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;

/** Tracks cache files removed from committed indexes without enumerating the cache directory. */
final class WallpaperRetirement {
    private static final long GRACE_MS = 7L * 24 * 60 * 60 * 1000;

    private WallpaperRetirement() {}

    static JSONObject remove(File folder, List<WallpaperFeed.Item> before, List<WallpaperFeed.Item> after,
                             String pinned, JSONObject history, long now) throws Exception {
        Set<String> live = new HashSet<>();
        for (WallpaperFeed.Item item : after) {
            if (item.original.isEmpty()) live.add(item.name());
        }
        for (WallpaperFeed.Item item : before) {
            if (!item.original.isEmpty()) continue;
            String name = item.name();
            if (!live.contains(name) && !history.has(name)) history.put(name, now);
        }
        JSONObject remaining = new JSONObject();
        for (Iterator<String> names = history.keys(); names.hasNext();) {
            String name = names.next();
            if (!WallpaperFeed.managed(name) || live.contains(name)) continue;
            long retired = history.optLong(name, now);
            File entry = new File(folder, name);
            if (pinned.contains(name) || retired < 0 || retired > now || now - retired < GRACE_MS) {
                remaining.put(name, retired < 0 || retired > now ? now : retired);
                continue;
            }
            try {
                if (entry.isFile() || Files.isSymbolicLink(entry.toPath())) Files.deleteIfExists(entry.toPath());
            } catch (Exception unavailable) {
                remaining.put(name, retired);
            }
        }
        return remaining;
    }
}
