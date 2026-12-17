package com.gathin.tvhome;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.regex.Pattern;

/** A self-contained, closed set of media shared by .cooltv and static HTTPS. */
final class PublishedCatalog {
    static final int LIMIT = 1 << 20;
    private static final Pattern ID = Pattern.compile("[a-z0-9][a-z0-9_-]{0,79}");
    private static final Pattern EXT = Pattern.compile("jpg|jpeg|png|webp|mp4");
    private static final Pattern CONTROL = Pattern.compile("[\\p{Cc}\\p{Cs}]");

    static final class Media {
        final String file, sha256, etag;
        final long bytes;
        final WallpaperDesign design;

        private Media(String work, String variant, JSONObject details) throws Exception {
            file = text(details.get("file"), 180);
            String prefix = "works/" + work + "/" + variant + ".";
            check(file.startsWith(prefix) && EXT.matcher(file.substring(prefix.length())).matches());
            sha256 = text(details.get("sha256"), 64);
            etag = text(details.get("etag"), 32);
            check(sha256.matches("[0-9a-f]{64}") && etag.matches("[0-9a-f]{32}"));
            Object size = details.get("bytes");
            check(size instanceof Integer || size instanceof Long);
            bytes = ((Number) size).longValue();
            check(bytes > 0 && bytes <= (file.endsWith(".mp4") ? WallpaperFeed.MAX_VIDEO : WallpaperFeed.MAX_BYTES));
            design = WallpaperDesign.read(details.optJSONObject("design"));
            check(!details.has("design") || design != null);
        }
    }

    final JSONObject works;
    final List<Media> media;
    final long bytes;

    private PublishedCatalog(JSONObject data) throws Exception {
        check(Integer.valueOf(1).equals(data.get("version")) && data.length() == 2);
        works = data.getJSONObject("works");
        List<Media> entries = new ArrayList<>();
        long total = 0, images = 0;
        for (Iterator<String> ids = works.keys(); ids.hasNext();) {
            String id = ids.next();
            check(ID.matcher(id).matches());
            JSONObject work = works.getJSONObject(id);
            check(!work.has("subscribed") || Boolean.TRUE.equals(work.get("subscribed")));
            if (work.has("excludedVariants")) {
                JSONArray excluded = work.getJSONArray("excludedVariants");
                check(excluded.length() == 0);
            }
            if (work.has("title")) text(work.get("title"), 150);
            if (work.has("collection") && !"".equals(work.get("collection"))) text(work.get("collection"), 40);
            JSONObject variants = work.getJSONObject("variants");
            JSONObject metadata = work.getJSONObject("metadata");
            check(variants.length() > 0 && variants.length() == metadata.length());
            check(!work.has("preferred") || variants.has(text(work.get("preferred"),80)));
            for (Iterator<String> it = variants.keys(); it.hasNext();) {
                String variant = it.next();
                check(ID.matcher(variant).matches());
                text(variants.get(variant), 70);
                Media item = new Media(id, variant, metadata.getJSONObject(variant));
                entries.add(item);
                total += item.bytes;
                if (!item.file.endsWith(".mp4")) images += item.bytes;
                check(entries.size() <= WallpaperFeed.MAX_FILES && total <= WallpaperFeed.MAX_TOTAL
                        && images <= WallpaperFeed.MAX_TOTAL / 6);
            }
        }
        check(!entries.isEmpty());
        bytes = total;
        media = Collections.unmodifiableList(entries);
    }

    static PublishedCatalog parse(byte[] input) throws WallpaperFeed.Failure {
        check(input != null && input.length > 0 && input.length <= LIMIT);
        try {
            String raw = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(input)).toString();
            new JsonTokens(raw).validateDocument();
            return new PublishedCatalog(new JSONObject(raw));
        } catch (Exception malformed) {
            throw new WallpaperFeed.Failure("壁纸清单无效或不完整");
        }
    }

    private static String text(Object raw, int limit) throws WallpaperFeed.Failure {
        check(raw instanceof String);
        String value = (String) raw;
        check(!value.trim().isEmpty() && value.codePointCount(0,value.length()) <= limit && !CONTROL.matcher(value).find());
        return value;
    }

    private static void check(boolean valid) throws WallpaperFeed.Failure {
        if (!valid) throw new WallpaperFeed.Failure("壁纸清单无效或不完整");
    }
}
