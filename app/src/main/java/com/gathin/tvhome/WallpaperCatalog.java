package com.gathin.tvhome;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** One immutable-in-use index per revision. Each browser gets its own editable work groups. */
final class WallpaperCatalog {
    private final Function<String,List<WallpaperFeed.Item>> decode;
    private volatile Index current;

    WallpaperCatalog(Function<String,List<WallpaperFeed.Item>> decode) { this.decode = decode; }

    private static final class Index {
        final String json;
        final File folder;
        final List<WallpaperFeed.Item> items;
        final Map<String,String> titles;
        final Map<String,WallpaperFeed.Item> byPath;

        Index(String json, File folder, List<WallpaperFeed.Item> items) {
            this.json = json;
            this.folder = folder;
            this.items = items;
            titles = WallpaperWorks.localTitles(items,folder);
            byPath = WallpaperWorks.localItems(items,folder);
        }
    }

    File knownFolder(String json) {
        Index found = current;
        return found != null && found.json.equals(json) ? found.folder : null;
    }

    private Index index(String json, File folder) {
        Index found = current;
        if (found == null || !found.json.equals(json) || !found.folder.equals(folder)) {
            // Build outside a monitor. A sync, the home screen and a browser may overlap.
            found = new Index(json,folder,decode.apply(json));
            current = found;
        }
        return found;
    }

    String title(String json, File folder, File file, String fallback) {
        return index(json,folder).titles.getOrDefault(file.getAbsolutePath(),fallback);
    }

    WallpaperFeed.Item lookup(String json, File folder, File file) {
        return WallpaperWorks.localItem(index(json,folder).byPath,file);
    }

    List<WallpaperWorks.Work> works(String json, File folder, Map<String,?> choices, boolean strict) {
        return works(json,folder,choices,strict,java.util.Collections.emptySet(),false);
    }

    List<WallpaperWorks.Work> works(String json, File folder, Map<String,?> choices, boolean strict,
                                    java.util.Set<String> excluded, boolean removedOnly) {
        List<WallpaperFeed.Item> ready = new ArrayList<>();
        for (WallpaperFeed.Item item : index(json,folder).items) {
            if (!item.subscribed) continue;
            boolean hidden = !excluded.isEmpty() && excluded.contains(LocalWallpapers.id(item));
            if (hidden != removedOnly) continue;
            try {
                File file = item.local(folder);
                if (strict ? item.matchesLocal(file) : file.isFile() && file.length()==item.size) {
                    ready.add(item);
                }
            } catch (Exception missing) { /* A replaced or missing file should disappear immediately. */ }
        }
        return WallpaperWorks.group(ready,choices);
    }
}
