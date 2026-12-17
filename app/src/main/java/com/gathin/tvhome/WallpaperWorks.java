package com.gathin.tvhome;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.ArrayList;
import java.util.Map;

/** Object paths identify the work and variant. Swapping the bytes never changes either ID. */
final class WallpaperWorks {
    static final class Work {
        final String id;
        final List<WallpaperFeed.Item> variants = new ArrayList<>();
        WallpaperFeed.Item selected;
        Work(String id) { this.id = id; }

        void select(String preference) {
            selected = variants.get(0);
            for (WallpaperFeed.Item item : variants) {
                if (item.variantId().equals(preference)) { selected = item; return; }
                if (item.preferred || !selected.preferred && "original".equals(item.variantId())) selected = item;
            }
        }

        WallpaperFeed.Item matching(String type) {
            if (matches(selected, type)) return selected;
            for (WallpaperFeed.Item item : variants) if (matches(item, type)) return item;
            return null;
        }

        private static boolean matches(WallpaperFeed.Item item, String type) {
            switch (type) {
                case "sound": return item.video() && item.audio;
                case "image": return !item.video();
                case "video": return item.video();
                default: return true;
            }
        }
    }

    static boolean subscribed(WallpaperFeed.Item item,boolean enabled,boolean listed,java.util.Set<String> excluded) {
        return enabled && !excluded.contains(item.variantId()) && published(item,listed);
    }

    // Staged uploads become visible only once the matching catalog has been published.
    static boolean published(WallpaperFeed.Item item, boolean listed) {
        return listed || item.catalogId().startsWith("flat/") || !item.variantId().matches("upl-[a-f0-9]{20}");
    }

    static Map<String,String> localTitles(List<WallpaperFeed.Item> items, File folder) {
        Map<String,String> result = new LinkedHashMap<>();
        Map<String,Integer> totals = new LinkedHashMap<>();
        for (WallpaperFeed.Item item : items) totals.merge(item.workId(), 1, Integer::sum);
        for (WallpaperFeed.Item item : items) {
            if (item.title.isEmpty()) continue;
            String label = item.title;
            if (totals.get(item.workId()) > 1 && !item.variantLabel.isEmpty())
                label += "（" + item.variantLabel + "）";
            try { result.put(item.local(folder).getAbsolutePath(), label); }
            catch (Exception ignored) { /* Skip an invalid reference without losing other titles. */ }
        }
        return result;
    }

    static Map<String,WallpaperFeed.Item> localItems(List<WallpaperFeed.Item> items, File folder) {
        Map<String,WallpaperFeed.Item> result = new LinkedHashMap<>();
        for (WallpaperFeed.Item item : items) {
            try {
                String path = item.local(folder).getAbsolutePath();
                // Identical remote media can reuse one original. Its path alone cannot select a variant.
                result.put(path, result.containsKey(path) ? null : item);
            } catch (Exception ignored) { /* Skip an invalid reference. */ }
        }
        return result;
    }

    static WallpaperFeed.Item localItem(Map<String,WallpaperFeed.Item> items, File file) {
        if (file == null) return null;
        WallpaperFeed.Item item = items.get(file.getAbsolutePath());
        return item != null && item.matchesLocal(file) ? item : null;
    }

    static List<Work> group(List<WallpaperFeed.Item> items, Map<String,?> settings) {
        Map<String,Work> works = new LinkedHashMap<>();
        for (WallpaperFeed.Item item : items) {
            if (item.subscribed) works.computeIfAbsent(item.workId(), Work::new).variants.add(item);
        }
        for (Work work : works.values()) {
            Object choice = settings.get(work.variants.get(0).preferenceKey());
            work.select(choice instanceof String ? (String) choice : "");
        }
        List<Work> sorted = new ArrayList<>(works.values());
        sorted.sort((a,b) -> Integer.compare(a.selected.sortIndex, b.selected.sortIndex));
        return sorted;
    }
}
