package com.gathin.tvhome;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Assume;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public final class LocalImportTest {
    private static final byte[] IMAGE = {1, 2, 3, 4};
    private static final byte[] OTHER_IMAGE = {1, 6, 7, 8};
    private static final byte[] INVALID_MEDIA = {0, 2, 3, 4};
    private static final String PREFIX = "tv/live/works/";

    @Rule public TemporaryFolder disk = new TemporaryFolder();

    // The importer delegates media decoding to the caller. Exercise that contract without Android.
    private static final WallpaperFeed.Validator DECODE = (file, item) -> {
        assertTrue(file.getName().endsWith(".part"));
        assertEquals(item.size, file.length());
        byte[] data = Files.readAllBytes(file.toPath());
        if (data[0] != 1) return false;
        item.width = 3840;
        item.height = 2160;
        item.fps = item.video() ? 30 : 0;
        item.audio = item.video();
        return true;
    };
    private static final WallpaperFeed.Validator NO_DECODE = (file, item) -> {
        fail("This import should not decode media");
        return false;
    };

    @Test public void namedKitsCanReuseTheSameWorkIdWithoutColliding() throws Exception {
        File input=write(disk.newFolder("input"),"air.jpg",IMAGE);
        File cache=disk.newFolder("cache");
        LocalImport.Result a=file(input).named("群像").apply(cache,List.of(),DECODE);
        LocalImport.Result b=file(input).named("画报").apply(cache,a.entries,DECODE);
        List<WallpaperFeed.Item> saved=WallpaperIndex.read(WallpaperIndex.write(b.entries));
        assertEquals(2,saved.size());
        assertEquals("群像",saved.get(0).kit);
        assertEquals("画报",saved.get(1).kit);
        org.junit.Assert.assertNotEquals(saved.get(0).workId(),saved.get(1).workId());
        org.junit.Assert.assertNotEquals(saved.get(0).name(),saved.get(1).name());
        assertEquals(1,file(input).named("群像").apply(cache,saved,NO_DECODE).reused);
    }

    @Test public void importsOneFileByContentAndReusesItUnderAnotherName() throws Exception {
        File source = disk.newFolder("source");
        File cache = disk.newFolder("cache");
        File original = write(source, "远山 + 夏日.JPG", IMAGE);
        LocalImport.Result first = file(original).apply(cache, List.of(), DECODE);
        assertEquals(1, first.added);
        assertEquals(0, first.skipped);
        WallpaperFeed.Item item = only(first);
        assertTrue(item.imported);
        assertTrue(item.key.startsWith(PREFIX + "file-"));
        assertEquals("original", item.variantId());
        assertEquals("远山 + 夏日", item.title);
        assertEquals(md5(IMAGE), item.etag);
        assertTrue(item.name().startsWith("local-"));
        assertTrue(WallpaperFeed.managed(item.name()));
        assertArrayEquals(IMAGE, Files.readAllBytes(item.local(cache).toPath()));
        assertArrayEquals(IMAGE, Files.readAllBytes(original.toPath()));

        File renamed = write(source, "山脉.jpg", IMAGE);
        List<WallpaperFeed.Item> saved = WallpaperIndex.read(WallpaperIndex.write(first.entries));
        LocalImport.Result second = file(renamed).apply(cache, saved, NO_DECODE);
        assertEquals(1, second.reused);
        assertEquals(0, second.added);
        assertEquals(0, second.updated);
        assertEquals(item.key, only(second).key);
        assertEquals(item.title, only(second).title);
        assertEquals(item.stamp, only(second).stamp);
        assertEquals(item.name(), only(second).name());
        assertEquals(3840, only(second).width);
        assertEquals(1, cache.list().length);
        assertArrayEquals(IMAGE, Files.readAllBytes(renamed.toPath()));
    }

    @Test public void storesGeneratedDesignWithTheCachedMediaAndDoesNotAnalyzeItAgain() throws Exception {
        File source = disk.newFolder("source");
        File cache = disk.newFolder("cache");
        File input = write(source, "群山.mp4", IMAGE);
        WallpaperDesign recommendation = WallpaperDesign.read("right", "#FFFFFF", "#79A6FF", 40, "contain", "auto");
        AtomicInteger samples = new AtomicInteger();

        LocalImport.Result imported = file(input).apply(cache, List.of(), DECODE, (staged, item) -> {
            assertEquals(cache, staged.getParentFile());
            assertTrue(item.video());
            assertEquals(2160, item.height);
            samples.incrementAndGet();
            return recommendation;
        });
        List<WallpaperFeed.Item> saved = WallpaperIndex.read(WallpaperIndex.write(imported.entries));
        Files.delete(input.toPath());
        WallpaperFeed.Item item = saved.get(0);
        assertArrayEquals(IMAGE, Files.readAllBytes(item.local(cache).toPath()));
        assertEquals(recommendation, item.design);
        assertEquals("群山", item.title);
        assertEquals(1, samples.get());

        LocalImport.Result again = file(write(source, "重命名.mp4", IMAGE)).apply(cache, saved, NO_DECODE,
                (staged, entry) -> { throw new AssertionError("Same valid media has a saved design"); });
        assertEquals(1, again.reused);
        assertEquals(recommendation, only(again).design);
        assertEquals(item.stamp, only(again).stamp);
    }

    @Test public void loadsADesignFromAFileIdentifiedByWorkAndVariantWithoutADigest() throws Exception {
        File source = disk.newFolder("source");
        File cache = disk.newFolder("cache");
        write(source, "works/ridge/original.jpg", IMAGE);
        JSONObject work = designedWork("青岭", "bottom-right");
        JSONObject metadata = work.getJSONObject("metadata").getJSONObject("original");
        metadata.remove("etag");
        metadata.remove("sha256");
        catalog(source, new JSONObject().put("ridge", work));

        LocalImport.Result imported = tree(source).apply(cache, List.of(), DECODE,
                (staged, entry) -> { throw new AssertionError("Use supplied manifest design"); });
        WallpaperFeed.Item item = only(imported);
        assertNotNull(item.design);
        assertEquals("bottom-right", item.design.layout);
        assertEquals("manual", item.design.mode);
        assertEquals(90, item.design.desktopScale);

        // The manifest's layout is still the local baseline if a later import has no design.
        catalog(source, new JSONObject().put("ridge", new JSONObject().put("title", "青岭")));
        LocalImport.Result reimported = tree(source).apply(cache, imported.entries, NO_DECODE,
                (staged, entry) -> { throw new AssertionError("Keep the saved baseline"); });
        assertEquals(item.design, only(reimported).design);
        assertEquals(1, reimported.reused);
    }

    @Test public void acceptsWellFormedMediaWhenNoPreviewCanBeSampled() throws Exception {
        File cache = disk.newFolder("cache");
        File input = write(disk.newFolder("source"), "远峰.jpg", IMAGE);
        LocalImport.Result result = file(input).apply(cache, List.of(), (part, item) -> {
            item.width = 1080;
            item.height = 1920;
            return true;
        }, (staged, entry) -> null);
        WallpaperDesign design = only(result).design;
        assertEquals("contain", design.fit);
        assertEquals("auto", design.mode);
        assertEquals(100, design.tone);
    }

    @Test public void importsPublishedTreeAndKeepsSameCloudAndLocalIdsSeparate() throws Exception {
        File base = disk.newFolder("source");
        File live = new File(base, "tv/live");
        File cache = disk.newFolder("cache");
        write(live, "works/ridge/original.jpg", IMAGE);
        write(live, "works/ridge/motion.mp4", OTHER_IMAGE);
        write(base, "related/ridge/photo.jpg", IMAGE);
        write(live, "works/ridge/nested/off-scope.jpg", IMAGE);
        writeText(live, "_icons.v1.json", "invalid unrelated icon catalog");
        JSONObject ridge = new JSONObject().put("title", "青岭").put("collection", "山川")
                .put("preferred", "motion").put("order", 7)
                .put("variants", new JSONObject().put("original", "静态").put("motion", "动态"));
        catalog(live, new JSONObject().put("ridge", ridge));

        WallpaperFeed.Item cloud = new WallpaperFeed.Item(PREFIX + "ridge/original.jpg", md5(IMAGE), IMAGE.length);
        Path cloudPath = cloud.local(cache).toPath();
        Files.write(cloudPath, IMAGE);
        LocalImport.Result result = tree(base).apply(cache, List.of(cloud), DECODE);
        assertEquals(2, result.added);
        assertEquals(0, result.skipped);
        assertEquals(3, result.entries.size());
        org.junit.Assert.assertNull(result.icons);
        assertTrue(cloud.same(WallpaperIndex.in(result.entries, false).get(0)));
        WallpaperFeed.Item picture = variant(result, "original");
        WallpaperFeed.Item motion = variant(result, "motion");
        assertEquals("ridge", picture.catalogId());
        assertEquals("local/ridge", picture.workId());
        assertEquals(cloud.key, picture.key);
        assertFalse(cloud.same(picture));
        assertNotEquals(cloudPath, picture.local(cache).toPath());
        assertEquals("青岭", picture.title);
        assertEquals("静态", picture.variantLabel);
        assertEquals("山川", motion.collection);
        assertEquals(7, motion.sortIndex);
        assertFalse(picture.preferred);
        assertTrue(motion.preferred);
        assertTrue(motion.video());
        assertEquals(30, motion.fps);
        assertTrue(motion.audio);
        assertArrayEquals(IMAGE, Files.readAllBytes(cloudPath));
    }

    @Test public void changingCatalogKeepsMediaAndUpdatesOnlyItsIndexedMetadata() throws Exception {
        File source = disk.newFolder("source");
        File cache = disk.newFolder("cache");
        File original = write(source, "works/ridge/original.jpg", IMAGE);
        catalog(source, new JSONObject().put("ridge", designedWork("青岭", "left")));
        LocalImport.Result imported = tree(source).apply(cache, List.of(), DECODE);
        assertEquals(1, imported.added);
        WallpaperFeed.Item before = only(imported);
        assertEquals("left", before.design.layout);

        catalog(source, new JSONObject().put("ridge", designedWork("远岭", "bottom-right")));
        LocalImport.Result changed = tree(source).apply(cache,
                WallpaperIndex.read(WallpaperIndex.write(imported.entries)), NO_DECODE);
        WallpaperFeed.Item after = only(changed);
        assertEquals(0, changed.added);
        assertEquals(1, changed.updated);
        assertEquals(0, changed.skipped);
        assertEquals(0, changed.reused);
        assertEquals("远岭", after.title);
        assertEquals("bottom-right", after.design.layout);
        assertEquals(before.stamp, after.stamp);
        assertEquals(before.local(cache), after.local(cache));
        assertEquals(before.width, after.width);
        assertEquals(1, cache.list().length);
        assertArrayEquals(IMAGE, Files.readAllBytes(original.toPath()));
        assertArrayEquals(IMAGE, Files.readAllBytes(after.local(cache).toPath()));
    }

    @Test public void skipsUnsupportedAndUnpublishedFilesBeforeValidation() throws Exception {
        File source = disk.newFolder("source");
        File cache = disk.newFolder("cache");
        write(source, "works/ridge/original.jpg", IMAGE);
        write(source, "works/ridge/broken.png", INVALID_MEDIA);
        write(source, "works/ridge/unsupported.gif", OTHER_IMAGE);
        write(source, "works/ridge/.hidden.jpg", OTHER_IMAGE);
        write(source, "works/ridge/excluded.jpg", OTHER_IMAGE);
        write(source, "works/ridge/upl-01010101010101010101.jpg", OTHER_IMAGE);
        write(source, "works/disabled/original.jpg", OTHER_IMAGE);
        write(source, "works/unlisted/original.jpg", OTHER_IMAGE);
        catalog(source, new JSONObject()
                .put("ridge", new JSONObject().put("excludedVariants", new JSONArray().put("excluded")))
                .put("disabled", new JSONObject().put("subscribed", false)));
        AtomicInteger validations = new AtomicInteger();
        LocalImport.Result result = tree(source).apply(cache, List.of(), (part, item) -> {
            validations.incrementAndGet();
            return DECODE.valid(part, item);
        });
        assertEquals(1, result.added);
        assertEquals(1, result.skipped);
        assertEquals(2, validations.get());
        assertEquals("original", only(result).variantId());
        assertEquals(1, cache.list().length);
        assertTrue(result.summary().contains(result.issue));
        assertFalse(result.issue.isEmpty());
    }

    @Test public void rejectsInvalidCatalogsAndDuplicateVariantIdentifiers() throws Exception {
        File source = disk.newFolder("source");
        File cache = disk.newFolder("cache");
        write(source, "works/ridge/original.jpg", IMAGE);
        writeText(source, "_catalog.v1.json", "{");
        assertThrows(org.json.JSONException.class, () -> tree(source));
        writeText(source, "_catalog.v1.json", "{\"version\":2,\"works\":{}}");
        assertThrows(IOException.class, () -> tree(source));
        catalog(source, new JSONObject().put("ridge", new JSONObject()
                .put("excludedVariants", new JSONArray().put("original").put("original"))));
        assertThrows(WallpaperFeed.Failure.class, () -> tree(source).apply(cache, List.of(), NO_DECODE));

        catalog(source, new JSONObject().put("ridge", new JSONObject()));
        write(source, "works/ridge/original.png", IMAGE);
        assertThrows(IOException.class, () -> tree(source));
        assertEquals(0, cache.list().length);
    }

    @Test public void mismatchedHashAndFailedDecodeLeavePreviousVersionAndInputFilesIntact() throws Exception {
        File source = disk.newFolder("source");
        File cache = disk.newFolder("cache");
        File input = write(source, "works/ridge/original.jpg", IMAGE);
        LocalImport.Result first = tree(source).apply(cache, List.of(), DECODE);
        Path cached = only(first).local(cache).toPath();

        Files.write(input.toPath(), OTHER_IMAGE);
        JSONObject oldHash = new JSONObject().put("sha256", sha256(IMAGE));
        catalog(source, new JSONObject().put("ridge", new JSONObject()
                .put("metadata", new JSONObject().put("original", oldHash))));
        LocalImport.Result mismatched = tree(source).apply(cache, first.entries, NO_DECODE);
        assertRetained(first, mismatched, cache);
        assertArrayEquals(OTHER_IMAGE, Files.readAllBytes(input.toPath()));

        Files.write(input.toPath(), INVALID_MEDIA);
        catalog(source, new JSONObject().put("ridge", new JSONObject()));
        LocalImport.Result corrupt = tree(source).apply(cache, first.entries, DECODE);
        assertRetained(first, corrupt, cache);
        assertArrayEquals(INVALID_MEDIA, Files.readAllBytes(input.toPath()));
        assertArrayEquals(IMAGE, Files.readAllBytes(cached));
    }

    @Test public void diskImportsRejectFileLinksAndDoNotDescendIntoDirectoryLinks() throws Exception {
        File source = disk.newFolder("source");
        File outside = disk.newFolder("outside");
        File cache = disk.newFolder("cache");
        File image = write(outside, "hidden.jpg", OTHER_IMAGE);
        write(source, "works/ridge/original.jpg", IMAGE);
        Path fileLink = new File(source, "works/ridge/linked.jpg").toPath();
        Path directoryLink = new File(source, "works/linked-work").toPath();
        try {
            link(fileLink, image.toPath());
            link(directoryLink, outside.toPath());
            LocalImport.Result imported = tree(source).apply(cache, List.of(), DECODE);
            assertEquals(1, imported.added);
            assertEquals(0, imported.skipped);
            assertEquals("original", only(imported).variantId());
            LocalImport.Result direct = file(fileLink.toFile()).apply(cache, List.of(), NO_DECODE);
            assertEquals(1, direct.skipped);
            assertTrue(direct.entries.isEmpty());
            assertArrayEquals(OTHER_IMAGE, Files.readAllBytes(image.toPath()));
        } finally {
            Files.deleteIfExists(directoryLink);
            Files.deleteIfExists(fileLink);
        }
    }

    @Test public void repeatedImportReplacesACacheLinkWithoutTouchingItsTarget() throws Exception {
        File source = disk.newFolder("source");
        File cache = disk.newFolder("cache");
        File input = write(source, "original.jpg", IMAGE);
        LocalImport.Result imported = file(input).apply(cache, List.of(), DECODE);
        WallpaperFeed.Item previous = only(imported);
        Path cached = previous.local(cache).toPath();
        Path backup = disk.newFolder("outside").toPath().resolve("untouched.jpg");
        FileTime cacheTime = Files.getLastModifiedTime(cached);
        Files.write(backup, OTHER_IMAGE);
        Files.setLastModifiedTime(backup, cacheTime);
        Files.delete(cached);
        try {
            link(cached, backup);
            LocalImport.Result repaired = file(input).apply(cache, imported.entries, DECODE);
            assertEquals(0, repaired.reused);
            assertEquals(1, repaired.updated);
            assertEquals(0, repaired.skipped);
            assertFalse(Files.isSymbolicLink(cached));
            assertArrayEquals(IMAGE, Files.readAllBytes(cached));
            assertArrayEquals(OTHER_IMAGE, Files.readAllBytes(backup));
            assertEquals(cacheTime, Files.getLastModifiedTime(backup));
        } finally {
            if (Files.isSymbolicLink(cached)) Files.delete(cached);
        }
    }

    private static LocalImport file(File source) throws Exception {
        return LocalImport.files(List.of(new ImportNodes.Disk(source)));
    }

    private static LocalImport tree(File root) throws Exception {
        return LocalImport.tree(new ImportNodes.Disk(root));
    }

    private static WallpaperFeed.Item only(LocalImport.Result result) {
        assertEquals(1, result.entries.size());
        return result.entries.get(0);
    }

    private static WallpaperFeed.Item variant(LocalImport.Result result, String id) {
        return WallpaperIndex.in(result.entries, true).stream()
                .filter(item -> id.equals(item.variantId())).findFirst().orElseThrow();
    }

    private static void assertRetained(LocalImport.Result old, LocalImport.Result attempt, File cache) {
        assertEquals(0, attempt.added);
        assertEquals(0, attempt.updated);
        assertEquals(1, attempt.skipped);
        assertTrue(only(old).same(only(attempt)));
        assertEquals(only(old).stamp, only(attempt).stamp);
        assertEquals(1, cache.list().length);
    }

    private static JSONObject designedWork(String title, String layout) throws Exception {
        JSONObject design = new JSONObject().put("layout", layout).put("foreground", "#FFFFFF")
                .put("accent", "#CFAF78").put("shade", 30).put("fit", "contain").put("mode", "manual")
                .put("desktopScale", 90);
        JSONObject original = new JSONObject().put("etag", md5(IMAGE)).put("sha256", sha256(IMAGE))
                .put("design", design);
        return new JSONObject().put("title", title)
                .put("metadata", new JSONObject().put("original", original));
    }

    private static void catalog(File root, JSONObject works) throws Exception {
        writeText(root, "_catalog.v1.json", new JSONObject().put("version", 1).put("works", works).toString());
    }

    private static File write(File root, String relative, byte[] bytes) throws IOException {
        Path path = new File(root, relative).toPath();
        Files.createDirectories(path.getParent());
        return Files.write(path, bytes).toFile();
    }

    private static void writeText(File root, String relative, String text) throws IOException {
        write(root, relative, text.getBytes(StandardCharsets.UTF_8));
    }

    private static String md5(byte[] bytes) throws Exception {
        return "\"" + HexFormat.of().formatHex(MessageDigest.getInstance("MD5").digest(bytes)) + "\"";
    }

    private static String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    private static void link(Path link, Path target) {
        try {
            Files.createSymbolicLink(link, target);
        } catch (IOException | UnsupportedOperationException | SecurityException unavailable) {
            Assume.assumeNoException("Symbolic links are unavailable", unavailable);
        }
    }
}
