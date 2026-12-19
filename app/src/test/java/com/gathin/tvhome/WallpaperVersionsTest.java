package com.gathin.tvhome;

import static org.junit.Assert.*;
import com.gathin.tvhome.WallpaperPlaylistStore.Entry;
import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class WallpaperVersionsTest {
    @Rule public TemporaryFolder temp=new TemporaryFolder();

    private WallpaperFeed.Item item(String scope,String version) throws Exception {
        WallpaperFeed.Item item=new WallpaperFeed.Item(OssWallpaperSource.PREFIX+"works/night/"+version,
                "\"etag\"",3,true,scope);
        item.title="星环天文台";
        File file=item.local(temp.getRoot());
        Files.write(file.toPath(),new byte[]{1,2,3});
        item.stamp=file.lastModified();
        return item;
    }

    @Test public void retiredVersionsMoveOnlyToDownloadedSiblingsAndKeepPresetOrder() throws Exception {
        File folder=temp.getRoot();
        String prefix=OssWallpaperSource.PREFIX+"works/sky/";
        WallpaperFeed.Item old=new WallpaperFeed.Item(prefix+"wide.jpg","\"old\"",3,false,"a");
        WallpaperFeed.Item next=new WallpaperFeed.Item(prefix+"clean.jpg","\"new\"",3,false,"a");
        WallpaperFeed.Item other=new WallpaperFeed.Item(prefix+"wide.jpg","\"old\"",3,false,"b");
        List<WallpaperFeed.Item> items=Arrays.asList(old,next,other);
        for(WallpaperFeed.Item i:items) {
            File f=i.local(folder);
            Files.write(f.toPath(),new byte[]{1,2,3});
            i.stamp=f.lastModified();
        }
        org.json.JSONObject works=new org.json.JSONObject("{\"sky\":{\"replacements\":{\"wide\":\"clean\"}}}");
        assertTrue(WallpaperReplacements.resolve(works,"a",items,folder,Collections.emptySet()).isEmpty());
        old.subscribed=other.subscribed=false;
        assertTrue(WallpaperReplacements.resolve(new org.json.JSONObject(),"a",items,folder,Collections.emptySet()).isEmpty());
        assertTrue(WallpaperReplacements.resolve(works,"a",items,folder,
                Collections.singleton(LocalWallpapers.id(next))).isEmpty());
        java.util.Map<String,WallpaperReplacements.Change> rules=
                WallpaperReplacements.resolve(works,"a",items,folder,Collections.emptySet());
        assertEquals(1,rules.size());
        Entry first=new Entry("first","1",false),last=new Entry(other.local(folder).getAbsolutePath(),"3",false);
        Entry middle=new Entry(old.local(folder).getAbsolutePath(),"2",false);
        List<WallpaperPlaylistStore.Playlist> lists=new ArrayList<>();
        lists.add(new WallpaperPlaylistStore.Playlist("id","name",Arrays.asList(first,middle,last),300,true).numbered(2));
        assertEquals(1,WallpaperReplacements.update(lists,rules));
        assertEquals(0,WallpaperReplacements.update(lists,rules));
        assertEquals(2,lists.get(0).number);
        assertTrue(lists.get(0).random);
        assertSame(first,lists.get(0).entries.get(0));
        assertSame(last,lists.get(0).entries.get(2));
        assertEquals(next.local(folder).getAbsolutePath(),lists.get(0).entries.get(1).path);
        Files.delete(next.local(folder).toPath());
        assertTrue(WallpaperReplacements.resolve(works,"a",items,folder,Collections.emptySet()).isEmpty());
    }

    @Test public void changingTheVisibleEditionRefreshesTheSameGalleryCell() throws Exception {
        WallpaperVersions group=new WallpaperVersions();
        for(String file:new String[]{"wide.jpg","clean.jpg","loop.mp4","art.jpg","title.jpg"}) {
            WallpaperFeed.Item i=item("shared",file);
            group.add(i,i.local(temp.getRoot()));
        }
        Entry other=new Entry("other","other",false);
        List<Entry> gallery=new ArrayList<>(Arrays.asList(other,group.entry(0)));
        assertTrue(group.bindGallery(gallery,group.entry(1),0));
        assertSame(group.entry(1),gallery.get(1));
        assertFalse(group.bindGallery(gallery,group.entry(1),0));
        assertTrue(group.bindGallery(gallery,group.entry(2),0));
        assertTrue(gallery.get(1).video);
        assertSame(other,gallery.get(0));
        assertTrue(group.bindGallery(gallery,group.entry(2),1));
        assertFalse(gallery.get(1).video);
        assertTrue(group.bindGallery(gallery,group.entry(1),2));
        assertTrue(gallery.get(1).video);
        assertFalse(group.bindGallery(gallery,other,0));
        assertEquals("加入",WallpaperVersions.action(null,group.entry(0)));
        assertEquals("",WallpaperVersions.action(group.entry(0),group.entry(0)));
        assertEquals("选用",WallpaperVersions.action(group.entry(0),group.entry(1)));
        for(int i=0;i<group.size();i++) {
            int first=group.firstVisible(i);
            assertTrue(i>=first && i<first+WallpaperVersions.WINDOW);
            assertEquals(new int[]{0,0,1,2,2}[i],first);
        }
    }

    @Test public void pickerMatchesSourceAndOnlyOffersPlayableSiblings() throws Exception {
        WallpaperFeed.Item photo=item("first","art.jpg"),video=item("first","loop.mp4"),
                other=item("second","art.jpg"),gone=item("first","old.jpg");
        gone.subscribed=false;
        WallpaperCatalog index=new WallpaperCatalog(j->Arrays.asList(photo,other,gone,video));
        File folder=temp.getRoot(),file=photo.local(folder);
        WallpaperVersions versions=index.versions("v",folder,file,Collections.emptySet());
        assertEquals(2,versions.size());
        assertSame(video,versions.at(versions.step(0,-1)));
        assertEquals(0,versions.step(1,1));
        assertNull(index.versions("v",folder,other.local(folder),Collections.emptySet()));
        assertNull(index.versions("v",folder,file,Collections.singleton(LocalWallpapers.id(video))));
        assertNull(index.versions("v",folder,file,Collections.singleton(LocalWallpapers.id(photo))));
        Files.delete(video.local(folder).toPath());
        assertNull(index.versions("v",folder,file,Collections.emptySet()));
    }

    @Test public void swappingInPlaceCannotAppendAnotherVersionOrMoveItsNeighbors() throws Exception {
        WallpaperFeed.Item a=item("kit","art.jpg"),b=item("kit","loop.mp4");
        File folder=temp.getRoot();
        WallpaperVersions versions=new WallpaperCatalog(j->Arrays.asList(a,b))
                .versions("v",folder,a.local(folder),Collections.emptySet());
        Entry before=new Entry("one","1",false),after=new Entry("three","3",false);
        List<Entry> list=new ArrayList<>(Arrays.asList(before,versions.entry(0),after));
        assertEquals(1,versions.position(list));
        assertTrue(versions.replace(list,versions.entry(0).path,versions.entry(1).path));
        assertSame(before,list.get(0));
        assertSame(after,list.get(2));
        assertTrue(list.get(1).video);
        assertEquals(3,list.size());
        assertFalse(versions.replace(list,versions.entry(0).path,versions.entry(1).path));
        assertFalse(versions.replace(list,versions.entry(1).path,before.path));
        assertEquals(versions.entry(1).path,list.get(1).path);
        assertEquals(versions.entry(0).path,versions.matching(list.get(1),1).path);
        assertEquals(versions.entry(1).path,versions.matching(list.get(1),0).path);
    }
}
