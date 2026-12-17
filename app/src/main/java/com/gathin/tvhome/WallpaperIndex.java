package com.gathin.tvhome;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** A single gallery index. The storage namespace keeps imported versions separate from cloud copies. */
final class WallpaperIndex {
    private WallpaperIndex() {}

    static List<WallpaperFeed.Item> read(String index) {
        List<WallpaperFeed.Item> result = new ArrayList<>();
        try {
            JSONArray array = new JSONArray(index);
            for (int i = 0; i < array.length(); i++) {
                JSONObject o = array.getJSONObject(i);
                boolean imported = o.optBoolean("imported");
                String scope = o.optString("sourceScope");
                if (!scope.isEmpty() && !scope.matches(imported?"[0-9a-f]{64}":"(?:https:)?[0-9a-f]{64}")) continue;
                WallpaperFeed.Item item = new WallpaperFeed.Item(
                        o.getString("key"), o.getString("etag"), o.getLong("size"), imported, scope);
                item.kit=o.optString("kit","");
                item.stamp = o.optLong("stamp");
                item.original = o.optString("local", "");
                item.title = o.optString("title", "");
                item.variantLabel = o.optString("label", "");
                item.preferred = o.optBoolean("preferred", false);
                item.subscribed = o.optBoolean("subscribed", true);
                item.preferenceRevision = o.optString("preferenceRevision", "");
                item.collection = o.optString("collection", "");
                item.sortIndex = o.optInt("order", Integer.MAX_VALUE);
                item.audio = o.optBoolean("audio", false);
                item.width = o.optInt("width"); item.height = o.optInt("height"); item.fps = o.optInt("fps");
                item.design = WallpaperDesign.read(o.optJSONObject("design"));
                if (item.supported()) result.add(item);
            }
        } catch (Exception ignored) { /* local metadata never prevents Home from starting */ }
        return result;
    }

    private static WallpaperDesign catalogDesign(JSONObject work, WallpaperFeed.Item item) {
        JSONObject metadata = work.optJSONObject("metadata");
        JSONObject variant = metadata == null ? null : metadata.optJSONObject(item.variantId());
        return variant != null && WallpaperDesign.matchesEtag(item.etag, variant.opt("etag"))
                ? WallpaperDesign.read(variant.optJSONObject("design")) : null;
    }

    static void select(JSONObject titles,List<WallpaperFeed.Item> objects) throws Exception {
        Map<String,Set<String>> excluded = new java.util.HashMap<>();
        for (java.util.Iterator<String> it = titles.keys(); it.hasNext();) {
            String id = it.next();
            JSONObject work = titles.optJSONObject(id);
            if (work == null || work.has("subscribed") && !(work.opt("subscribed") instanceof Boolean))
                throw new WallpaperFeed.Failure("作品订阅状态无效");
            if (!work.has("excludedVariants")) continue;
            JSONArray list = work.getJSONArray("excludedVariants");
            if (list.length() > WallpaperFeed.MAX_FILES) throw new WallpaperFeed.Failure("退订版本过多");
            Set<String> variants = new HashSet<>();
            for (int i = 0; i < list.length(); i++) {
                Object value = list.get(i);
                if (!(value instanceof String) || ((String)value).isEmpty() || !variants.add((String)value))
                    throw new WallpaperFeed.Failure("退订版本无效");
            }
            excluded.put(id, variants);
        }
        for (WallpaperFeed.Item object : objects) if (WallpaperFeed.validKey(object.key)) {
            JSONObject work = titles.optJSONObject(object.catalogId());
            JSONObject labels = work == null ? null : work.optJSONObject("variants");
            object.subscribed = WallpaperWorks.subscribed(object, work != null && work.optBoolean("subscribed", true),
                    labels != null && labels.has(object.variantId()), excluded.getOrDefault(object.catalogId(), Collections.emptySet()));
        }
    }

    static void annotate(WallpaperFeed.Item item, JSONObject work) {
        item.design = work == null ? null : catalogDesign(work, item);
        if (work != null) {
            item.title = work.optString("title", "");
            item.subscribed = item.subscribed && work.optBoolean("subscribed", true);
            item.collection = work.optString("collection", "");
            item.preferenceRevision = work.optString("preferenceRevision", "");
            item.sortIndex = work.optInt("order", Integer.MAX_VALUE);
            item.preferred = item.variantId().equals(work.optString("preferred", ""));
            JSONObject labels = work.optJSONObject("variants");
            if (labels != null) item.variantLabel = labels.optString(item.variantId(), "");
        }
    }

    static JSONObject encode(WallpaperFeed.Item item) throws Exception {
        JSONObject entry = new JSONObject().put("imported",item.imported).put("key", item.key).put("etag", item.etag).put("size", item.size)
                .put("stamp", item.stamp).put("local", item.original).put("title", item.title)
                .put("preferred", item.preferred).put("label", item.variantLabel)
                .put("subscribed", item.subscribed).put("order", item.sortIndex)
                .put("preferenceRevision", item.preferenceRevision).put("collection", item.collection)
                .put("width", item.width).put("height", item.height).put("fps", item.fps).put("audio", item.audio);
        if (!item.kit.isEmpty()) entry.put("kit",item.kit);
        if (item.design!=null) entry.put("design",item.design.json());
        if (!item.sourceScope.isEmpty()) entry.put("sourceScope", item.sourceScope);
        return entry;
    }

    static String write(List<WallpaperFeed.Item> items) throws Exception {
        JSONArray result = new JSONArray();
        for (WallpaperFeed.Item item : items) result.put(encode(item));
        return result.toString();
    }

    static List<WallpaperFeed.Item> in(List<WallpaperFeed.Item> items,boolean local) {
        List<WallpaperFeed.Item> result=new ArrayList<>();
        for (WallpaperFeed.Item item : items) if(item.imported==local) result.add(item);
        return result;
    }

    static List<WallpaperFeed.Item> cloud(List<WallpaperFeed.Item> items, String scope) {
        List<WallpaperFeed.Item> result = new ArrayList<>();
        for (WallpaperFeed.Item item : items) {
            if (!item.imported && item.sourceScope.equals(scope)) result.add(item);
        }
        return result;
    }

    static List<WallpaperFeed.Item> mergeCloud(List<WallpaperFeed.Item> previous,
                                               List<WallpaperFeed.Item> current, String scope) {
        List<WallpaperFeed.Item> result = new ArrayList<>(current);
        for (WallpaperFeed.Item item : previous) {
            if (item.imported || !item.sourceScope.equals(scope)) result.add(item);
        }
        return result;
    }
}
