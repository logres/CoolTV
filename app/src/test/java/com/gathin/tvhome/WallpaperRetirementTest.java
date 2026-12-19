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

    @Test public void oldSubscriptionGetsGraceAndStaysWhileReferencedByAPreset() throws Exception {
        File cache = disk.newFolder("cache");
        WallpaperFeed.Item before = item("one", false);
        WallpaperFeed.Item after = item("two", false);
        Path oldFile = Files.write(before.local(cache).toPath(), CONTENT);
        Path current = Files.write(after.local(cache).toPath(), CONTENT);
        List<WallpaperFeed.Item> active = List.of(after);

        JSONObject retired = remove(cache, List.of(before), active, "", new JSONObject(), FIRST);
        assertEquals(FIRST, retired.getLong(before.name()));
        retired = remove(cache, active, active, "", retired, FIRST + WEEK - 1);
        assertEquals(FIRST, retired.getLong(before.name()));
        assertTrue(Files.exists(oldFile));
        retired = remove(cache, active, active, oldFile.toAbsolutePath().toString(),
                retired, FIRST + WEEK);
        assertTrue(Files.exists(oldFile));
        assertTrue(retired.has(before.name()));

        retired = remove(cache, active, active, "", retired, FIRST + WEEK);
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

        JSONObject remaining = remove(cache, List.of(original), List.of(), "", prior,
                FIRST + WEEK);
        assertEquals(originals.toPath().resolve(original.original), userFile);
        assertArrayEquals(CONTENT, Files.readAllBytes(userFile));
        assertArrayEquals(CONTENT, Files.readAllBytes(untrackedFile));
        assertFalse(remaining.has(outside));
    }

    private JSONObject remove(File cache,List<WallpaperFeed.Item> before,List<WallpaperFeed.Item> after,
                              String pin,JSONObject old,long now) throws Exception {
        WallpaperRetirement plan=new WallpaperRetirement(cache,before,after,
                java.util.Set.of(new File(pin).getName()),old,now);
        plan.clear(now,false);
        return plan.history;
    }

    @Test public void optOutAgesFromFirstObservationAndResubscribeResetsIt() throws Exception {
        File dir=disk.newFolder("cache");
        WallpaperFeed.Item remote=item("r",false);
        Path path=Files.write(remote.local(dir).toPath(),CONTENT);
        remote.subscribed=false;
        List<WallpaperFeed.Item> list=List.of(remote);
        JSONObject first=remove(dir,list,list,"",new JSONObject(),FIRST);
        assertEquals(FIRST,first.getLong(remote.name()));
        remote.subscribed=true;
        JSONObject active=remove(dir,list,list,"",first,FIRST+WEEK);
        assertEquals(0,active.length());
        remote.subscribed=false;
        JSONObject second=remove(dir,list,list,"",active,FIRST+WEEK+1);
        assertTrue(Files.exists(path));
        remove(dir,list,list,"",second,FIRST+WEEK*2+1);
        assertFalse(Files.exists(path));
    }

    @Test public void manualReclaimNeverTouchesImportsLiveSharedFilesOrPins() throws Exception {
        File dir=disk.newFolder("cache");
        WallpaperFeed.Item a=item("a",true),b=item("b",false),c=item("c",false),d=item("d",false);
        List<WallpaperFeed.Item> all=List.of(a,b,c,d);
        for(WallpaperFeed.Item entry:all) Files.write(entry.local(dir).toPath(),CONTENT);
        c.subscribed=false;
        d.subscribed=false;
        JSONObject stale=new JSONObject().put(a.name(),FIRST).put(b.name(),FIRST);
        WallpaperRetirement plan=new WallpaperRetirement(dir,all,List.of(b,c,d),
                java.util.Set.of(c.name()),stale,FIRST+WEEK);
        assertEquals(CONTENT.length,plan.bytes);
        assertEquals(CONTENT.length,plan.clear(FIRST+WEEK,true));
        for(WallpaperFeed.Item entry:List.of(a,b,c)) assertTrue(entry.local(dir).exists());
        assertFalse(d.local(dir).exists());
    }

    private static WallpaperFeed.Item item(String revision, boolean imported) {
        return new WallpaperFeed.Item("tv/live/works/ridge/original.jpg", "\"" + revision + "\"", CONTENT.length,
                imported);
    }
}
