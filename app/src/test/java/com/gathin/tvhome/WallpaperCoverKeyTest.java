package com.gathin.tvhome;

import java.io.File;
import java.nio.file.Files;
import org.junit.Test;
import org.junit.Rule;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class WallpaperCoverKeyTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    @Test public void existingDownloadsKeepTheirCoverAndReplacementsNeverUseAnOlderEdition() throws Exception {
        File file = temp.newFile("edition.jpg");
        Files.write(file.toPath(),new byte[]{4,6,0});
        long stamp=file.lastModified();
        String key = WallpaperThumbnailCache.localKey(file,3,stamp);
        assertEquals("local-v1:"+file.getAbsolutePath()+":3:"+stamp,key);
        assertEquals(key,WallpaperThumbnailCache.key(file,"other"));
        assertEquals(key+":detail-fit-v3:1920x1080",WallpaperThumbnailCache.detailKey(key,1920,1080));
        assertNotEquals(key,WallpaperThumbnailCache.localKey(file,4,stamp));
        assertTrue(file.setLastModified(stamp+5000));
        assertNotEquals(key,WallpaperThumbnailCache.key(file,"other"));
        assertEquals("remote-v1:other",WallpaperThumbnailCache.key(null,"other"));
    }

    @Test public void cacheUsesTheSameClockAsTheDownloadIndexWhenFileTimesHaveDifferentPrecision() throws Exception {
        File disk=temp.newFile("clock.jpg");
        Files.write(disk.toPath(),new byte[]{1,2,3});
        assertTrue(disk.setLastModified(1797108000123L));
        // On the TV, the precision reported by NIO and java.io.File can differ.
        File legacy=new File(disk.getPath()) {
            @Override public long lastModified() { return 1797108000000L; }
        };
        WallpaperFeed.Item item=new WallpaperFeed.Item(OssWallpaperSource.PREFIX+"clock.jpg","etag",3);
        item.stamp=legacy.lastModified();
        assertTrue(item.matchesLocal(legacy));
        assertEquals(WallpaperThumbnailCache.localKey(legacy,item.size,item.stamp),WallpaperThumbnailCache.key(legacy,null));
    }
}
