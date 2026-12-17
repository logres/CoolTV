package com.gathin.tvhome;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public final class CloudIconCacheTest {
    @Rule public final TemporaryFolder directory = new TemporaryFolder();

    @Test public void completeListingsDistinguishRemovalFromMalformedUpdates() throws Exception {
        WallpaperFeed.Item icons=new WallpaperFeed.Item(OssWallpaperSource.ICONS_KEY,"\"v2\"",99);
        assertEquals(icons,CloudIconSubscription.listed(java.util.Collections.singletonList(icons)));
        assertEquals(null,CloudIconSubscription.listed(java.util.Collections.emptyList()));
        assertThrows(IOException.class,()->CloudIconSubscription.listed(java.util.Arrays.asList(icons,icons)));
        assertThrows(IOException.class,()->CloudIconSubscription.listed(java.util.Collections.singletonList(
                new WallpaperFeed.Item(OssWallpaperSource.ICONS_KEY,"bad",0))));
    }

    @Test public void atomicallyReplacesPayloadAndRevisionTogether() throws Exception {
        File cache = new File(directory.getRoot(), "icons");
        byte[] one = "{\"version\":1,\"icons\":[]}".getBytes(StandardCharsets.UTF_8);
        byte[] two = "{\"icons\":[],\"version\":1}".getBytes(StandardCharsets.UTF_8);

        new CloudIconCache("\"rev-one\"", one).write(cache);
        File pending = new File(directory.getRoot(), "icons.next");
        Files.write(pending.toPath(), two);
        assertEquals("\"rev-one\"", CloudIconCache.read(cache).etag);
        assertArrayEquals(one, CloudIconCache.read(cache).bytes);

        new CloudIconCache("\"rev-two\"", two).write(cache);
        CloudIconCache saved = CloudIconCache.read(cache);
        assertArrayEquals(two, saved.bytes);
        assertEquals("\"rev-two\"", saved.etag);
        assertFalse(pending.exists());
    }

    @Test public void rejectsCorruptedPayloadAndRetainsCacheOnWriteFailure() throws Exception {
        File cache = new File(directory.getRoot(), "icons");
        byte[] one = "{\"version\":1,\"icons\":[]}".getBytes(StandardCharsets.UTF_8);
        new CloudIconCache("\"rev-one\"", one).write(cache);

        File blocked = new File(directory.getRoot(), "icons.next");
        assertTrue(blocked.mkdir());
        assertThrows(IOException.class, () -> new CloudIconCache("\"rev-two\"", one).write(cache));
        assertEquals("\"rev-one\"", CloudIconCache.read(cache).etag);

        try (RandomAccessFile update = new RandomAccessFile(cache, "rw")) {
            update.seek(4 + 2 + "\"rev-one\"".length() + 4);
            update.writeByte(' ');
        }
        assertThrows(IOException.class, () -> CloudIconCache.read(cache));
    }

    @Test public void onlyAcceptsBoundedSizesAndQuotedEtags() {
        assertTrue(CloudIconCache.validObject("\"AA22-lower_1\"", CloudIconCatalog.MAX_BYTES));
        assertFalse(CloudIconCache.validObject("\"abc\"", CloudIconCatalog.MAX_BYTES + 1L));
        assertFalse(CloudIconCache.validObject("\"abc\"", 0));
        assertFalse(CloudIconCache.validObject("abc", 128));
        assertFalse(CloudIconCache.validObject("\"" + "A".repeat(129) + "\"", 128));
        assertFalse(CloudIconCache.validObject("\"abc\"\r\n", 128));
    }
}
