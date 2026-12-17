package com.gathin.tvhome;

import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class WallpaperRetirementTest {
    private static final long FIRST = 1_800_000_000_000L;
    private static final long WEEK = 7L * 24 * 60 * 60 * 1000;
    private static final byte[] CONTENT = {1, 2, 3};

    @Rule public TemporaryFolder disk = new TemporaryFolder();

    @Test public void oldImportGetsGraceAndStaysWhileReferencedByAPreset() throws Exception {
        File cache = disk.newFolder("cache");
        WallpaperFeed.Item before = item("one", true);
        WallpaperFeed.Item after = item("two", true);
        Path oldFile = Files.write(before.local(cache).toPath(), CONTENT);
        Path current = Files.write(after.local(cache).toPath(), CONTENT);
        List<WallpaperFeed.Item> active = List.of(after);

        JSONObject retired = WallpaperRetirement.remove(cache, List.of(before), active, "", new JSONObject(), FIRST);
        assertEquals(FIRST, retired.getLong(before.name()));
        retired = WallpaperRetirement.remove(cache, active, active, "", retired, FIRST + WEEK - 1);
        assertEquals(FIRST, retired.getLong(before.name()));
        assertTrue(Files.exists(oldFile));
        retired = WallpaperRetirement.remove(cache, active, active, oldFile.toAbsolutePath().toString(),
                retired, FIRST + WEEK);
        assertTrue(Files.exists(oldFile));
        assertTrue(retired.has(before.name()));

        retired = WallpaperRetirement.remove(cache, active, active, "", retired, FIRST + WEEK);
        assertFalse(Files.exists(oldFile));
        assertFalse(retired.has(before.name()));
        assertArrayEquals(CONTENT, Files.readAllBytes(current));
    }

    @Test public void retirementDoesNotScanOrDeleteUntrackedFilesAndOriginalMedia() throws Exception {
        File cache = disk.newFolder("cache");
        File originals = disk.newFolder("wallpapers");
        WallpaperFeed.Item original = item("one", false);
        original.original = "user-original.jpg";
        Path userFile = Files.write(original.local(cache).toPath(), CONTENT);
        WallpaperFeed.Item untracked = item("other", true);
        Path untrackedFile = Files.write(untracked.local(cache).toPath(), CONTENT);
        String outside = "../wallpapers/" + userFile.getFileName();
        JSONObject prior = new JSONObject().put(outside, FIRST);

        JSONObject remaining = WallpaperRetirement.remove(cache, List.of(original), List.of(), "", prior,
                FIRST + WEEK);
        assertEquals(originals.toPath().resolve(original.original), userFile);
        assertArrayEquals(CONTENT, Files.readAllBytes(userFile));
        assertArrayEquals(CONTENT, Files.readAllBytes(untrackedFile));
        assertFalse(remaining.has(outside));
    }

    private static WallpaperFeed.Item item(String revision, boolean imported) {
        return new WallpaperFeed.Item("tv/live/works/ridge/original.jpg", "\"" + revision + "\"", CONTENT.length,
                imported);
    }
}
