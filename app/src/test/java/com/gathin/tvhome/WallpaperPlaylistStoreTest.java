package com.gathin.tvhome;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

public class WallpaperPlaylistStoreTest {
    @Test public void editingOrderOnlyAffectsTheDraft() {
        WallpaperPlaylistStore.Entry a = new WallpaperPlaylistStore.Entry("a","A",false);
        WallpaperPlaylistStore.Entry b = new WallpaperPlaylistStore.Entry("b","B",true);
        WallpaperPlaylistStore.Playlist original = new WallpaperPlaylistStore.Playlist("x","A",Arrays.asList(a,b),15,true);
        WallpaperPlaylistStore.Playlist edit = original.move(1,0);
        assertEquals("a",original.entries.get(0).path);
        assertEquals(2,original.entries.size());
        assertEquals("b",edit.entries.get(0).path);
        assertEquals(1,edit.remove(0).entries.size());
        assertEquals(2,edit.entries.size());
        assertEquals(15,edit.intervalSeconds);
        assertTrue(edit.random);
        assertEquals(original,original.move(0,-1));
    }

    @Test public void unavailableEntriesAreSkippedDuringPlayback() throws Exception {
        File root = Files.createTempDirectory("wallclock").toFile();
        File day = new File(root,"day.jpg"), night = new File(root,"night.mp4");
        Files.write(day.toPath(), new byte[]{1});
        Files.write(night.toPath(), new byte[]{1});
        WallpaperPlaylistStore.Entry a = new WallpaperPlaylistStore.Entry(day.getPath(),"1",false);
        WallpaperPlaylistStore.Entry b = new WallpaperPlaylistStore.Entry(night.getPath(),"2",true);
        WallpaperPlaylistStore.Playlist p = new WallpaperPlaylistStore.Playlist("a","A",Arrays.asList(a,b),300,true);
        Random rng = new Random(2);
        java.util.Set<String> failed = new java.util.HashSet<>();
        assertEquals(a,p.pick(1,failed,rng));
        assertEquals(b,p.pick(0,failed,rng));
        assertEquals(b,p.adjacent(a.path,1,failed));
        assertEquals(a,p.adjacent(b.path,-1,failed));
        failed.add(b.path);
        assertEquals(a,p.pick(0,failed,rng));
        failed.clear();
        assertTrue(night.delete());
        assertEquals(a,p.pick(1,failed,rng));
        assertEquals(a,p.adjacent(a.path,1,failed));
        assertTrue(day.delete());
        assertTrue(root.delete());
    }

    @Test public void savedOrderAndRenameSurviveAnIndexRoundTrip() {
        String old = "[{\"id\":\"jrpg\",\"name\":\"收藏\",\"entries\":[{\"path\":\"/old.jpg\"},"
                + "{\"path\":\"/other.mp4\",\"video\":true,\"slot\":\"unknown\"}]}]";
        WallpaperPlaylistStore.Playlist p = WallpaperPlaylistStore.readJson(old).get(0);
        assertEquals(2,p.entries.size());
        p = p.withEntries(Arrays.asList(p.entries.get(1),p.entries.get(0)))
                .withOptions("我的 JRPG",1800,true);
        String saved = WallpaperPlaylistStore.toJson(java.util.Collections.singletonList(p));
        WallpaperPlaylistStore.Playlist again = WallpaperPlaylistStore.readJson(saved).get(0);
        assertEquals("我的 JRPG",again.name);
        assertTrue(again.random);
        assertEquals(1800,again.intervalSeconds);
        assertEquals("/old.jpg",again.entries.get(1).path);
        assertTrue(again.entries.get(0).video);
        assertEquals("/other.mp4",again.entries.get(0).path);
        assertTrue(WallpaperPlaylistStore.readJson("[").isEmpty());
    }

    @Test public void optionEditsKeepTheMemberOrder() {
        WallpaperPlaylistStore.Entry a=new WallpaperPlaylistStore.Entry("/a","A",false);
        WallpaperPlaylistStore.Entry b=new WallpaperPlaylistStore.Entry("/b","B",true);
        WallpaperPlaylistStore.Playlist source=new WallpaperPlaylistStore.Playlist("id","Group",
                Arrays.asList(a,b),300,false);
        WallpaperPlaylistStore.Playlist changed=source.withOptions(source.name,60,true);
        assertEquals(Arrays.asList(a,b),changed.entries);
        assertEquals("id",changed.id);
        assertEquals(60,changed.intervalSeconds);
        assertTrue(changed.random);
        assertEquals(300,source.intervalSeconds);
        assertFalse(source.random);
    }

    @Test public void sequentialOrderWrapsAndInvalidPreviousStartsAtFirst() {
        assertEquals(0, WallpaperPlaylistStore.nextIndex(3, -1, false, new Random(1)));
        assertEquals(2, WallpaperPlaylistStore.nextIndex(3, 1, false, new Random(1)));
        assertEquals(0, WallpaperPlaylistStore.nextIndex(3, 2, false, new Random(1)));
        assertEquals(-1, WallpaperPlaylistStore.nextIndex(0, -1, false, new Random(1)));
    }

    @Test public void randomOrderDoesNotRepeatWhenAlternativesExist() {
        for (int previous = 0; previous < 4; previous++) {
            Random rng = new Random(previous);
            for (int i = 0; i < 100; i++) {
                int next = WallpaperPlaylistStore.nextIndex(4, previous, true, rng);
                assertTrue(next >= 0 && next < 4);
                assertTrue(next != previous);
            }
        }
        Random rng = new Random(3);
        boolean sawLast = false;
        for (int i = 0; i < 100; i++) sawLast |= WallpaperPlaylistStore.nextIndex(4, -1, true, rng) == 3;
        assertTrue(sawLast);
    }

    @Test public void missingAndEmptyFilesAreSkippedAcrossImageAndVideo() throws Exception {
        File directory = Files.createTempDirectory("playlist").toFile();
        File picture = new File(directory, "picture.jpg");
        try (FileOutputStream out = new FileOutputStream(picture)) { out.write(1); }
        File empty = new File(directory, "empty.mp4");
        assertTrue(empty.createNewFile());
        List<WallpaperPlaylistStore.Entry> entries = Arrays.asList(
                new WallpaperPlaylistStore.Entry(picture.getAbsolutePath(), "Picture", false),
                new WallpaperPlaylistStore.Entry(new File(directory, "gone.mp4").getAbsolutePath(), "Gone", true),
                new WallpaperPlaylistStore.Entry(empty.getAbsolutePath(), "Empty", true));
        assertEquals(1, WallpaperPlaylistStore.available(entries).size());
        assertEquals("Picture", WallpaperPlaylistStore.available(entries).get(0).title);
        assertFalse(WallpaperPlaylistStore.validInterval(10));
        assertTrue(WallpaperPlaylistStore.validInterval(15));
    }
}
