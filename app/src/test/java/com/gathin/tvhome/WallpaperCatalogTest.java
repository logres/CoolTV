package com.gathin.tvhome;

import java.io.File;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class WallpaperCatalogTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    private WallpaperFeed.Item local(File folder, String variant) throws Exception {
        WallpaperFeed.Item item = new WallpaperFeed.Item(
                OssWallpaperSource.PREFIX+"works/coastal-light/"+variant+".jpg","\"etag\"",3);
        item.title = "海岸微光";
        File file = item.local(folder);
        Files.write(file.toPath(), new byte[]{1,2,3});
        item.stamp = file.lastModified();
        return item;
    }

    @Test public void repeatedMenuVisitsReuseMetadataButNeverPersistACursorOrOverride() throws Exception {
        File folder=temp.newFolder();
        WallpaperFeed.Item a=local(folder,"print"), b=local(folder,"plain");
        AtomicInteger reads=new AtomicInteger();
        WallpaperCatalog catalog=new WallpaperCatalog(index -> {
            reads.incrementAndGet();
            return "v1".equals(index) ? Arrays.asList(a,b) : Collections.singletonList(a);
        });
        List<WallpaperWorks.Work> gallery=catalog.works("v1",folder,Collections.emptyMap(),true);
        assertSame(a,gallery.get(0).selected);
        gallery.get(0).variants.clear();
        assertSame(b,catalog.works("v1",folder,Collections.singletonMap(b.preferenceKey(),"plain"),false)
                .get(0).selected);
        assertSame(b,catalog.lookup("v1",folder,b.local(folder)));
        assertTrue(catalog.title("v1",folder,a.local(folder),"unknown").contains("海岸微光"));
        assertEquals(1,reads.get());
        assertNull(catalog.lookup("v2",folder,b.local(folder)));
        assertEquals(1,catalog.works("v2",folder,Collections.emptyMap(),true).get(0).variants.size());
        assertEquals(2,reads.get());
    }

    @Test public void changesOnDiskAndUnsubscriptionsSurviveAnIndexHit() throws Exception {
        File folder=temp.newFolder();
        WallpaperFeed.Item a=local(folder,"print"), b=local(folder,"plain");
        b.subscribed=false;
        WallpaperCatalog catalog=new WallpaperCatalog(json -> Arrays.asList(a,b));
        assertEquals(1,catalog.works("v",folder,Collections.emptyMap(),true).get(0).variants.size());
        File file=a.local(folder);
        assertTrue(file.setLastModified(a.stamp+5000));
        assertTrue(catalog.works("v",folder,Collections.emptyMap(),true).isEmpty());
        assertNull(catalog.lookup("v",folder,file));
        assertFalse(catalog.works("v",folder,Collections.emptyMap(),false).isEmpty());
        Files.delete(file.toPath());
        assertTrue(catalog.works("v",folder,Collections.emptyMap(),false).isEmpty());
        assertTrue(catalog.works("v",temp.newFolder(),Collections.emptyMap(),true).isEmpty());
    }
}
