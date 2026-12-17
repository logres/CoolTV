package com.gathin.tvhome;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.attribute.FileTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

public final class WallpaperDesignTest {
    private static final byte[] MEDIA = {1, 2, 3, 4};
    private static final String MEDIA_ETAG = "\"08D6C05A21512A79A1DFEB9D2A8F262F\"";
    private static final WallpaperFeed.Validator VALID = (file, item) -> {
        item.width = 1600;
        item.height = 900;
        return Arrays.equals(MEDIA, Files.readAllBytes(file.toPath()));
    };

    @Rule public final TemporaryFolder root = new TemporaryFolder();

    @Test public void requiresCompleteValidValues() {
        WallpaperDesign design = WallpaperDesign.read("bottom-right", "#161C2C", "#c043a2", 90, "paper", "manual");
        assertNotNull(design);
        assertEquals("bottom-right", design.layout);
        assertEquals("#161C2C", design.foreground);
        assertEquals("#C043A2", design.accent);
        assertEquals(90, design.shade);
        assertEquals("paper", design.fit);
        assertEquals("manual", design.mode);
        WallpaperDesign equivalent = WallpaperDesign.read("bottom-right", "#161C2C", "#C043A2", 90L, "paper", "manual");
        assertEquals(design, equivalent);
        assertEquals(design.hashCode(), equivalent.hashCode());

        assertNotNull(WallpaperDesign.read("left", "#FFFFFF", "#000000", 0, "cover", "auto"));
        assertNotNull(WallpaperDesign.read("right", "#FFFFFF", "#000000", 50, "contain", "manual"));
        assertNotNull(WallpaperDesign.read("bottom-left", "#FFFFFF", "#000000", 80, "paper", "auto"));
        assertNull(WallpaperDesign.read("center", "#FFFFFF", "#000000", 20, "cover", "auto"));
        assertNull(WallpaperDesign.read("left", "#EEEEEE", "#000000", 20, "cover", "auto"));
        assertNull(WallpaperDesign.read("left", "#FFFFFF", "#000", 20, "cover", "auto"));
        assertNull(WallpaperDesign.read("left", "#FFFFFF", "#000000", 20, "stretch", "auto"));
        assertNull(WallpaperDesign.read("left", "#FFFFFF", "#000000", 20, "cover", null));
        for (Object invalid : new Object[]{-1, 91, 1.5, "30", true, Double.NaN})
            assertNull(WallpaperDesign.read("left", "#FFFFFF", "#000000", invalid, "cover", "auto"));
    }

    @Test public void subscriptionScaleSurvivesOfflinePlaybackAndLegacyDesignsStayAdaptive() throws Exception {
        WallpaperDesign old=WallpaperDesign.read("left","#161C2C","#C41A1A",0,"paper","auto");
        org.json.JSONObject published=old.json();
        assertFalse(published.has("desktopScale"));
        assertEquals(old,WallpaperDesign.read(published));
        for (int percent : new int[]{70,86,100}) {
            WallpaperDesign fresh=WallpaperDesign.read(published.put("desktopScale",percent));
            assertNotEquals(old,fresh);
            assertEquals(percent,fresh.desktopScale);
            assertEquals(fresh,WallpaperDesign.read(new org.json.JSONObject(fresh.json().toString())));
        }
        for (Object invalid : new Object[]{-1,69,101,"86",90.5,true,org.json.JSONObject.NULL})
            assertEquals(old,WallpaperDesign.read(published.put("desktopScale",invalid)));
        assertNull(WallpaperDesign.read(published.put("fit","unexpected")));
    }

    @Test public void toneIsOptionalAndDoesNotReplaceMenuShadeOrAHandTunedLayout() throws Exception {
        org.json.JSONObject json=WallpaperDesign.read("left","#161C2C","#DEB032",8,"paper","manual")
                .json().put("desktopScale",84);
        WallpaperDesign old=WallpaperDesign.read(json);
        assertFalse(old.json().has("tone"));
        for(int level:new int[]{20,68,85,100}) {
            WallpaperDesign d=WallpaperDesign.read(json.put("tone",level));
            assertNotEquals(old,d);
            assertEquals(level,d.tone);
            assertEquals(8,d.shade);
            assertEquals("manual",d.mode);
            assertEquals(84,d.desktopScale);
            assertEquals(d,WallpaperDesign.read(new org.json.JSONObject(d.json().toString())));
        }
        for(Object invalid:new Object[]{19,101,"90",75.5,false,org.json.JSONObject.NULL})
            assertEquals(old,WallpaperDesign.read(json.put("tone",invalid)));
    }

    @Test public void matchesOnlyTheDeclaredMediaRevision() {
        assertTrue(WallpaperDesign.matchesEtag(MEDIA_ETAG, "08d6c05a21512a79a1dfeb9d2a8f262f"));
        assertTrue(WallpaperDesign.matchesEtag("\"08D6C05A21512A79A1DFEB9D2A8F262F-12\"", "08d6c05a21512a79a1dfeb9d2a8f262f-12"));
        assertTrue(WallpaperDesign.matchesEtag("\"Opaque_A\"", "\"Opaque_A\""));
        assertFalse(WallpaperDesign.matchesEtag("\"Opaque_A\"", "opaque_a"));
        assertFalse(WallpaperDesign.matchesEtag(MEDIA_ETAG, "08d6c05a21512a79a1dfeb9d2a8f262e"));
        assertFalse(WallpaperDesign.matchesEtag(MEDIA_ETAG, "08d6c05a21512a79a1dfeb9d2a8f262f-1"));
        assertFalse(WallpaperDesign.matchesEtag(MEDIA_ETAG, null));
        assertFalse(WallpaperDesign.matchesEtag(MEDIA_ETAG, 123));
        assertFalse(WallpaperDesign.matchesEtag("\"\"", ""));
    }

    @Test public void metadataRefreshUsesTheSameFilesWithoutDownloadingMedia() throws Exception {
        File cache = root.newFolder("oss-wallpapers");
        File original = new File(root.newFolder("wallpapers"), "pre-subscription.jpg");
        Files.write(original.toPath(), MEDIA);
        WallpaperFeed.Item full = item("full.jpg", MEDIA_ETAG, "left");
        WallpaperFeed.Item wide = item("wide.jpg", "\"opaque\"", "right");

        WallpaperFeed.Result first = WallpaperFeed.refresh(new Feed(full, wide), cache, Collections.emptyList(), VALID);
        assertEquals(1, first.adopted);
        assertEquals(1, first.added);
        File managed = wide.local(cache);
        assertEquals(original, full.local(cache));
        long originalStamp = original.lastModified();
        long managedStamp = managed.lastModified();

        WallpaperFeed.Item fullUpdated = item("full.jpg", MEDIA_ETAG, "bottom-right");
        WallpaperFeed.Item wideUpdated = item("wide.jpg", "\"opaque\"", null);
        Feed metadataOnly = new Feed(fullUpdated, wideUpdated);
        WallpaperFeed.Result refreshed = WallpaperFeed.refresh(metadataOnly, cache, first.items, VALID);
        assertEquals(2, refreshed.kept);
        assertEquals(0, refreshed.downloaded);
        assertEquals(0, metadataOnly.downloads);
        assertEquals(originalStamp, original.lastModified());
        assertEquals(managedStamp, managed.lastModified());
        assertEquals(original, fullUpdated.local(cache));
        assertEquals(managed, wideUpdated.local(cache));
        Map<String,WallpaperFeed.Item> localItems = WallpaperWorks.localItems(refreshed.items, cache);
        assertSame(fullUpdated, WallpaperWorks.localItem(localItems, original));
        assertSame(wideUpdated, WallpaperWorks.localItem(localItems, managed));
        assertNull(wideUpdated.design);
    }

    @Test public void rejectsAnUnmappedPathOrChangedLocalFile() throws Exception {
        File cache = root.newFolder("oss-wallpapers");
        WallpaperFeed.Item wall = item("wide.jpg", MEDIA_ETAG, "bottom-left");
        File actual = wall.local(cache);
        Files.write(actual.toPath(), MEDIA);
        wall.stamp = actual.lastModified();
        Map<String,WallpaperFeed.Item> localItems = WallpaperWorks.localItems(Collections.singletonList(wall), cache);
        assertSame(wall, WallpaperWorks.localItem(localItems, actual));
        File unrelated = new File(root.newFolder("wallpapers"), actual.getName());
        Files.write(unrelated.toPath(), MEDIA);
        assertNull(WallpaperWorks.localItem(localItems, unrelated));
        Files.write(actual.toPath(), new byte[]{4, 3, 2, 1});
        Files.setLastModifiedTime(actual.toPath(), FileTime.fromMillis(wall.stamp + 4000));
        assertEquals(wall.size, actual.length());
        assertNull(WallpaperWorks.localItem(localItems, actual));
    }

    @Test public void ambiguousAdoptedPathCannotSelectAnotherVariantsDesign() throws Exception {
        File cache = root.newFolder("oss-wallpapers");
        File original = new File(root.newFolder("wallpapers"), "prior.jpg");
        Files.write(original.toPath(), MEDIA);
        WallpaperFeed.Item first = item("first.jpg", MEDIA_ETAG, "left");
        WallpaperFeed.Item second = item("second.jpg", MEDIA_ETAG, null);
        WallpaperFeed.Item third = item("third.jpg", MEDIA_ETAG, "right");
        WallpaperFeed.Result result = WallpaperFeed.refresh(new Feed(first, second, third), cache, Collections.emptyList(), VALID);
        assertEquals(3, result.adopted);
        assertNotEquals(first.design, third.design);
        assertNull(WallpaperWorks.localItem(WallpaperWorks.localItems(result.items, cache), original));
    }

    private static WallpaperFeed.Item item(String variant, String etag, String layout) {
        WallpaperFeed.Item item = new WallpaperFeed.Item(OssWallpaperSource.PREFIX + "works/sample/" + variant, etag, MEDIA.length);
        if (layout != null) item.design = WallpaperDesign.read(layout, "#FFFFFF", "#000000", 30, "cover", "manual");
        return item;
    }

    private static final class Feed implements WallpaperFeed.Source {
        private final List<WallpaperFeed.Item> files;
        int downloads;

        Feed(WallpaperFeed.Item... files) { this.files = Arrays.asList(files); }

        @Override public List<WallpaperFeed.Item> list() { return files; }

        @Override public void download(WallpaperFeed.Item item, OutputStream out) throws IOException {
            downloads++;
            out.write(MEDIA);
        }
    }
}
