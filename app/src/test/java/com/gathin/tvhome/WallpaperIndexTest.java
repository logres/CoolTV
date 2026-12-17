package com.gathin.tvhome;

import org.json.JSONObject;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class WallpaperIndexTest {
    private static final String KEY = "tv/live/works/ridge/motion.mp4";
    private static final String ETAG = "\"833e57855ccffce038d5536109eafb68\"";

    @Test public void onlyWorksInTheCatalogAreSubscribed() throws Exception {
        WallpaperFeed.Item listed = new WallpaperFeed.Item(KEY, ETAG, 4096);
        WallpaperFeed.Item other = new WallpaperFeed.Item("tv/live/works/other/demo.jpg", ETAG, 4096);
        WallpaperIndex.select(new JSONObject().put("ridge", new JSONObject()), java.util.Arrays.asList(listed,other));
        assertTrue(listed.subscribed);
        assertFalse(other.subscribed);
    }

    @Test(expected = WallpaperFeed.Failure.class)
    public void malformedSubscriptionFlagCannotEnableDownloads() throws Exception {
        JSONObject work = new JSONObject().put("subscribed", "yes");
        WallpaperIndex.select(new JSONObject().put("ridge", work), java.util.Collections.emptyList());
    }

    @Test public void preservesImportedNamespaceAndPresentationAcrossIndexRoundTrip() throws Exception {
        WallpaperFeed.Item local = new WallpaperFeed.Item(KEY, ETAG, 4096, true);
        local.stamp = 13731;
        local.title = "青岭";
        local.variantLabel = "夜色";
        local.collection = "山川";
        local.preferred = true;
        local.subscribed = false;
        local.preferenceRevision = "v3";
        local.sortIndex = 10;
        local.width = 3840;
        local.height = 2160;
        local.fps = 30;
        local.audio = true;
        local.design = WallpaperDesign.read(new JSONObject().put("layout", "bottom-right")
                .put("foreground", "#FFFFFF").put("accent", "#AABBCC").put("shade", 30)
                .put("fit", "contain").put("mode", "manual").put("desktopScale", 90).put("tone", 80));
        assertNotNull(local.design);

        WallpaperFeed.Item cloud = new WallpaperFeed.Item(KEY, ETAG, 4096);
        cloud.original = "同名原片.mp4";
        List<WallpaperFeed.Item> restored = WallpaperIndex.read(WallpaperIndex.write(List.of(cloud, local)));
        assertEquals(2, restored.size());
        WallpaperFeed.Item savedCloud = WallpaperIndex.in(restored, false).get(0);
        WallpaperFeed.Item savedLocal = WallpaperIndex.in(restored, true).get(0);
        assertTrue(savedCloud.same(cloud));
        assertTrue(savedLocal.same(local));
        assertFalse(savedLocal.same(savedCloud));
        assertEquals(savedCloud.catalogId(), savedLocal.catalogId());
        assertEquals("variant:local/ridge:v3", savedLocal.preferenceKey());
        assertNotEquals(savedCloud.name(), savedLocal.name());
        assertEquals(13731, savedLocal.stamp);
        assertEquals("青岭", savedLocal.title);
        assertEquals("夜色", savedLocal.variantLabel);
        assertEquals("山川", savedLocal.collection);
        assertEquals(10, savedLocal.sortIndex);
        assertEquals(3840, savedLocal.width);
        assertEquals(2160, savedLocal.height);
        assertEquals(30, savedLocal.fps);
        assertTrue(savedLocal.audio);
        assertTrue(savedLocal.preferred);
        assertFalse(savedLocal.subscribed);
        assertEquals(local.design, savedLocal.design);
        assertEquals("同名原片.mp4", savedCloud.original);
        assertEquals("", savedLocal.original);
    }

    @Test public void readsOldCloudEntriesAndSkipsUnsupportedMediaReferences() {
        String stored = """
                [
                    {"key":"tv/live/works/ridge/../bad.jpg","etag":"\\\"a\\\"","size":10,"imported":true},
                    {"key":"tv/live/works/ridge/icon.gif","etag":"\\\"b\\\"","size":10,"imported":true},
                    {"key":"tv/live/works/ridge/original.jpg","etag":"\\\"c\\\"","size":10,"title":"旧主题"}
                ]
                """;
        List<WallpaperFeed.Item> entries = WallpaperIndex.read(stored);
        assertEquals(1, entries.size());
        WallpaperFeed.Item cloud = entries.get(0);
        assertFalse(cloud.imported);
        assertEquals("ridge", cloud.workId());
        assertEquals("旧主题", cloud.title);
        assertTrue(cloud.subscribed);
        assertNull(cloud.design);
        assertTrue(WallpaperIndex.in(entries, true).isEmpty());
        assertTrue(WallpaperIndex.read("invalid").isEmpty());
    }

    @Test public void switchingCloudSourcePreservesOfflineEntriesAndSeparatesIdenticalKeys() throws Exception {
        String first = source("first-bucket", "cn-hangzhou", "testonly12345678").scope();
        String second = source("second-bucket", "cn-hangzhou", "testonly12345678").scope();
        assertEquals(first, source("first-bucket", "cn-hangzhou", "rotatedkey123456").scope());
        assertNotEquals(first, source("first-bucket", "cn-shanghai", "testonly12345678").scope());
        assertNotEquals(first, second);

        WallpaperFeed.Item original = new WallpaperFeed.Item(KEY, ETAG, 4096, false, first);
        WallpaperFeed.Item fresh = new WallpaperFeed.Item(KEY, ETAG, 4096, false, second);
        WallpaperFeed.Item legacy = new WallpaperFeed.Item(KEY, ETAG, 4096);
        WallpaperFeed.Item local = new WallpaperFeed.Item(KEY, ETAG, 4096, true);
        List<WallpaperFeed.Item> before = List.of(original, legacy, local);
        assertTrue(WallpaperIndex.cloud(before, second).isEmpty());
        List<WallpaperFeed.Item> after = WallpaperIndex.read(WallpaperIndex.write(
                WallpaperIndex.mergeCloud(before, List.of(fresh), second)));
        assertEquals(4, after.size());
        assertTrue(original.same(WallpaperIndex.cloud(after, first).get(0)));
        assertTrue(fresh.same(WallpaperIndex.cloud(after, second).get(0)));
        assertTrue(legacy.same(WallpaperIndex.cloud(after, "").get(0)));
        assertTrue(local.same(WallpaperIndex.in(after, true).get(0)));
        assertNotEquals(original.name(), fresh.name());
        assertNotEquals(original.preferenceKey(), fresh.preferenceKey());
        assertNotEquals(original.name(), legacy.name());
        assertFalse(original.same(fresh));
        assertNotEquals(CloudIconSubscription.cacheName(first), CloudIconSubscription.cacheName(second));
        assertNotEquals(CloudIconSubscription.cacheName(""),
                CloudIconSubscription.cacheName(CloudIconSubscription.LOCAL_SOURCE));
        assertEquals(CloudIconSubscription.cacheName(""), CloudIconSubscription.cacheName("../invalid"));
    }

    @Test public void refreshingAFormerSourceUpdatesOnlyThatSourcePartition() throws Exception {
        String first = source("first-bucket", "cn-hangzhou", "testonly12345678").scope();
        String second = source("second-bucket", "cn-hangzhou", "testonly12345678").scope();
        WallpaperFeed.Item old = new WallpaperFeed.Item(KEY, ETAG, 4096, false, first);
        WallpaperFeed.Item replacement = new WallpaperFeed.Item(KEY, "\"updated\"", 4093, false, first);
        WallpaperFeed.Item other = new WallpaperFeed.Item(KEY, ETAG, 4096, false, second);
        List<WallpaperFeed.Item> merged = WallpaperIndex.mergeCloud(List.of(old, other), List.of(replacement), first);
        assertEquals(2, merged.size());
        assertTrue(replacement.same(WallpaperIndex.cloud(merged, first).get(0)));
        assertTrue(other.same(WallpaperIndex.cloud(merged, second).get(0)));
        assertEquals(old.workId(), replacement.workId());
        assertNotEquals(old.name(), replacement.name());
    }

    private static OssWallpaperSource source(String bucket, String region, String key) {
        return new OssWallpaperSource(bucket, region, key, "testonly1234567890");
    }
}
