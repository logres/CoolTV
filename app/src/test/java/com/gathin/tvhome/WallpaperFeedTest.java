package com.gathin.tvhome;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import static org.junit.Assert.*;

public class WallpaperFeedTest {
    @Rule public TemporaryFolder disk = new TemporaryFolder();
    private static final String PREFIX = "tv/live/";
    private static final String NAME = "海岸微光 + %&.jpg";
    private static WallpaperFeed.Item item(String key, String etag) {
        return new WallpaperFeed.Item(PREFIX + key, "\"" + etag + "\"", 4);
    }
    private static final WallpaperFeed.Validator VALID = (f,item) -> {
        item.width = 3840; item.height = 2160;
        return Files.readAllBytes(f.toPath())[0] == 1;
    };

    static class Fake implements WallpaperFeed.Source {
        List<WallpaperFeed.Item> objects;
        int received;
        byte[] value = {1, 2, 3, 4};
        Fake(WallpaperFeed.Item... items) { objects = Arrays.asList(items); }
        public List<WallpaperFeed.Item> list() throws IOException { return objects; }
        public void download(WallpaperFeed.Item item, OutputStream out) throws Exception {
            received++; out.write(value);
        }
    }

    private WallpaperFeed.Result run(Fake src, List<WallpaperFeed.Item> old) throws Exception {
        return WallpaperFeed.refresh(src, disk.getRoot(), old, VALID);
    }

    @Test public void v4DigestMatchesIndependentReference() throws Exception {
        OssWallpaperSource client = new OssWallpaperSource("test-wallpapers", "cn-hangzhou",
                "testonly12345678", "testonly12345678");
        assertTrue(client.authorization("", OssWallpaperSource.query(""), "20261214T130000Z")
                .endsWith("Signature=6ba8c6410ebfab31f8c45303e2f86377c8f4a7ededbf210b104f7df8d10700ac"));
        assertTrue(OssWallpaperSource.query("a+/==%").startsWith("continuation-token=a%2B%2F%3D%3D%25&"));
        assertEquals("tv/live/%E5%9B%BE%20%2B%20%25.jpg", OssWallpaperSource.encode(PREFIX+"图 + %.jpg",true));
    }

    private static String xml() {
        return "<?xml version=\"1.0\"?><ListBucketResult><Name>test</Name><Prefix>tv%2Flive%2F</Prefix>"
                + "<EncodingType>url</EncodingType><IsTruncated>false</IsTruncated><Contents><Key>"
                + OssWallpaperSource.encode(PREFIX+NAME, false) + "</Key><ETag>&quot;ABCD&quot;</ETag>"
                + "<Size>4</Size></Contents><KeyCount>1</KeyCount></ListBucketResult>";
    }
    @Test public void listHandlesUnicodeAndTokens() throws Exception {
        String multi = xml().replace("false","true").replace("</ListBucketResult>",
                "<NextContinuationToken>xy+/=</NextContinuationToken></ListBucketResult>");
        OssWallpaperSource.Page page = OssWallpaperSource.parse(multi, "test");
        assertEquals("xy+/=", page.next);
        assertEquals(PREFIX+NAME, page.objects.get(0).key);
        assertEquals("\"ABCD\"", page.objects.get(0).etag);
    }
    @Test public void rejectIncompleteAndWrongPages() {
        for (String s : Arrays.asList(xml().replace("false","true"), xml().replace("Count>1","Count>0"),
                xml().replace("test","wrong"), xml().replace("live", "other"), "<!DOCTYPE x>"+xml()))
            assertThrows(Exception.class, () -> OssWallpaperSource.parse(s, "test"));
    }
    @Test public void keysDoNotSelectFilePathsOrEndpoints() throws Exception {
        for (String path : Arrays.asList("../a.jpg", "tv/live/a/../a.jpg", "tv/live//a.jpg", "tv/live/a\\b.jpeg",
                "tv/live/a.jpg.part", "tv/live/a.png\n", "other/a.jpg", "tv/live/.tmp/a.png"))
            assertFalse(path, WallpaperFeed.validKey(path));
        assertTrue(WallpaperFeed.validKey("tv/live/相册/封面.WeBP"));
        assertTrue(WallpaperFeed.managed(item(NAME,"abcd").name()));
        assertFalse(WallpaperFeed.managed("../"+item(NAME,"abcd").name()));
        assertThrows(IllegalArgumentException.class, () ->
                new OssWallpaperSource("bucket.example", "cn-hangzhou", "testonly12345678", "testonly12345678"));
    }
    @Test public void secondPollUsesCacheThenRedownloadsMissingFile() throws Exception {
        Fake server = new Fake(item(NAME,"a"));
        WallpaperFeed.Result one = run(server, Collections.emptyList());
        assertEquals(1,one.added);
        assertEquals(4,one.downloaded);
        WallpaperFeed.Result two = run(server, one.items);
        assertEquals(1, two.kept);
        assertEquals(0, two.downloaded);
        assertTrue(new File(disk.getRoot(), one.items.get(0).name()).delete());
        assertEquals(1, run(server, two.items).added);
        assertEquals(2,server.received);
    }
    @Test public void replacementDownloadsOnlyChangedObject() throws Exception {
        WallpaperFeed.Result first = run(new Fake(item("a.jpg","A"),item("b.jpg","B")), Collections.emptyList());
        Fake server = new Fake(item("a.jpg","A"),item("b.jpg","B2"));
        WallpaperFeed.Result result = run(server, first.items);
        assertEquals(1,server.received); assertEquals(1,result.kept);
        assertNotEquals(first.items.get(1).name(),result.items.get(1).name());
        assertTrue(new File(disk.getRoot(),first.items.get(1).name()).isFile());
    }
    @Test public void corruptReplacementRetainsPreviousAndRetries() throws Exception {
        WallpaperFeed.Result one = run(new Fake(item(NAME,"old")), Collections.emptyList());
        Fake failed = new Fake(item(NAME,"new"));
        for (byte[] bytes : new byte[][]{{0,0,0,0},{1,2}}) {
            failed.value = bytes;
            WallpaperFeed.Result bad = run(failed, one.items);
            assertEquals(1,bad.failed); assertEquals(0,bad.added);
            assertSame(one.items.get(0),bad.items.get(0));
            assertEquals(1,disk.getRoot().listFiles().length);
        }
        assertEquals(1,run(new Fake(item(NAME,"new")), one.items).added);
    }
    @Test public void emptyAndPartialListingsDoNotWipeOfflineLibrary() throws Exception {
        WallpaperFeed.Result old = run(new Fake(item(NAME,"a"),item("b.png","b")),Collections.emptyList());
        WallpaperFeed.Result held = run(new Fake(), old.items);
        assertTrue(held.emptyGuard); assertEquals(2, held.items.size());
        assertThrows(IOException.class, () -> run(new Fake() {
            @Override public List<WallpaperFeed.Item> list() throws IOException { throw new IOException("offline"); }
        }, old.items));
        assertEquals(2, disk.getRoot().listFiles().length);
        WallpaperFeed.Result deletion = run(new Fake(item("b.png","b")),old.items);
        assertEquals(1,deletion.removed); assertEquals(1,deletion.items.size());
        assertEquals(2,disk.getRoot().listFiles().length);
    }
    @Test public void limitsAndNoDuplicates() throws Exception {
        Fake server = new Fake(new WallpaperFeed.Item(PREFIX+NAME,"\"ab\"",WallpaperFeed.MAX_BYTES+1),
                item("d.avi","a"), item("foo.jpg","x\r\nx-test"));
        assertEquals(2,run(server,Collections.emptyList()).failed);
        assertEquals(0,server.received);
        assertThrows(IOException.class, () -> run(new Fake(item(NAME,"a"),item(NAME,"b")),Collections.emptyList()));
        assertThrows(IOException.class, () -> WallpaperFeed.copy(new ByteArrayInputStream(new byte[5]),new ByteArrayOutputStream(),4));
    }

    @Test public void retiringOneEditionLeavesItsSiblingSelectableAndReusesBothCachedFiles() throws Exception {
        WallpaperFeed.Item wide = item("works/fe-engage/artwork.jpg", "a");
        WallpaperFeed.Item tall = item("works/fe-engage/artwork-2.jpg", "b");
        WallpaperFeed.Result previous = run(new Fake(wide, tall), Collections.emptyList());
        Fake remote = new Fake(item("works/fe-engage/artwork.jpg", "a"), item("works/fe-engage/artwork-2.jpg", "b"));
        for (WallpaperFeed.Item f : remote.objects) {
            f.subscribed = WallpaperWorks.subscribed(f, true, true, Collections.singleton("artwork-2"));
        }
        WallpaperFeed.Result updated = run(remote, previous.items);
        assertEquals(1, updated.excluded);
        assertEquals(0, updated.downloaded);
        assertEquals(2, updated.items.size());
        List<WallpaperWorks.Work> visible = WallpaperWorks.group(updated.items, Collections.singletonMap("variant:fe-engage","artwork-2"));
        assertEquals(1, visible.size());
        assertEquals(1, visible.get(0).variants.size());
        assertEquals("artwork", visible.get(0).selected.variantId());
        assertTrue(tall.local(disk.getRoot()).isFile());
        WallpaperFeed.Result again = run(new Fake(item("works/fe-engage/artwork.jpg", "a"),item("works/fe-engage/artwork-2.jpg", "b")), updated.items);
        assertEquals(2, again.kept);
        assertEquals(0, again.downloaded);
    }
    @Test public void groupVariantsAndRememberAcrossReplacement() throws Exception {
        WallpaperFeed.Item logo = item("works/coastal-light/logo.jpg","A");
        WallpaperFeed.Item clean = item("works/coastal-light/clean.jpg","B");
        WallpaperFeed.Item unrelated = item("works/coastal-light-remix/clean.jpg","C");
        clean.preferred = true;
        List<WallpaperWorks.Work> first = WallpaperWorks.group(Arrays.asList(logo,clean,unrelated),Collections.emptyMap());
        assertEquals(2,first.size()); assertEquals(2,first.get(0).variants.size());
        assertSame(clean, first.get(0).selected);
        WallpaperFeed.Item next = item("works/coastal-light/logo.jpg","A2");
        assertNotEquals(logo.name(),next.name());
        List<WallpaperWorks.Work> changed = WallpaperWorks.group(Arrays.asList(clean,next),Collections.singletonMap("variant:coastal-light","logo"));
        assertSame(next,changed.get(0).selected);
        assertSame(clean,WallpaperWorks.group(Collections.singletonList(clean),Collections.singletonMap("variant:coastal-light","logo")).get(0).selected);
    }
    @Test public void audioFilterNeverCountsSilentVideoOrStills() {
        WallpaperFeed.Item silent = item("works/sky/4k.mp4","A");
        WallpaperFeed.Item sound = item("works/sky/hd-sound.mp4","B");
        sound.audio = true;
        WallpaperFeed.Item photo = item("works/sky/cover.png","C");
        WallpaperWorks.Work work = WallpaperWorks.group(Arrays.asList(silent,sound,photo), Collections.emptyMap()).get(0);
        assertSame(silent,work.matching("video")); assertSame(sound,work.matching("sound"));
        assertSame(photo,work.matching("image")); assertSame(silent,work.selected);
        sound.audio = false;
        assertNull(work.matching("sound"));
    }
    @Test public void adoptOriginalOnlyForMatchingBytesAndProtectItOnReplacement() throws Exception {
        File gallery = disk.newFolder("video-wallpapers"), cache = disk.newFolder("oss-wallpapers");
        File original = new File(gallery,"we-1.mp4");
        Files.write(original.toPath(),new byte[]{1,2,3,4});
        Fake server = new Fake(item("works/we-1/original.mp4","08D6C05A21512A79A1DFEB9D2A8F262F"));
        WallpaperFeed.Result first = WallpaperFeed.refresh(server,cache,Collections.emptyList(),VALID);
        assertEquals(1,first.adopted); assertEquals(0,server.received);
        assertEquals(original,first.items.get(0).local(cache));
        WallpaperFeed.Result changed = WallpaperFeed.refresh(new Fake(item("works/we-1/original.mp4","01010101010101010101010101010101")),
                cache,first.items,VALID);
        assertEquals(1,changed.added); assertEquals(cache,changed.items.get(0).local(cache).getParentFile());
        assertArrayEquals(new byte[]{1,2,3,4},Files.readAllBytes(original.toPath()));
    }
    @Test public void exclusionDoesNotFetchOrDeleteAndCanBeReversed() throws Exception {
        WallpaperFeed.Item a = item("works/title/a.jpg","a");
        WallpaperFeed.Item b = item("works/title/b.jpg","b");
        WallpaperFeed.Result current = run(new Fake(a,b),Collections.emptyList());
        File retained = a.local(disk.getRoot());
        WallpaperFeed.Item hiddenA = item("works/title/a.jpg","a");
        WallpaperFeed.Item hiddenB = item("works/title/b.jpg","b");
        hiddenA.subscribed = hiddenB.subscribed = false;
        Fake off = new Fake(hiddenA, hiddenB);
        WallpaperFeed.Result hidden = run(off, current.items);
        assertEquals(2,hidden.excluded); assertTrue(retained.isFile());
        assertEquals(0,off.received); assertFalse(hidden.emptyGuard);
        assertTrue(WallpaperWorks.group(hidden.items,Collections.emptyMap()).isEmpty());
        assertEquals(0,run(off,Collections.emptyList()).items.size());
        WallpaperFeed.Result back = run(new Fake(item("works/title/a.jpg","a"),item("works/title/b.jpg","b")),hidden.items);
        assertEquals(0,back.added); assertEquals(2,back.kept);
        assertEquals(1,WallpaperWorks.group(back.items,Collections.emptyMap()).size());
    }

    @Test public void onlyAChangedRemoteChoiceOverridesLocalVariantAndOrderIsStable() {
        WallpaperFeed.Item a = item("works/a/shot.jpg","x");
        WallpaperFeed.Item b = item("works/a/poster.jpg","y");
        WallpaperFeed.Item z = item("works/z/wide.jpg","z");
        a.preferred=true; z.sortIndex=1;
        List<WallpaperFeed.Item> data=Arrays.asList(a,b,z);
        java.util.Map<String,String> selections=Collections.singletonMap("variant:a","poster");
        List<WallpaperWorks.Work> list=WallpaperWorks.group(data,selections);
        assertSame(z,list.get(0).selected);assertSame(b,list.get(1).selected);
        a.preferenceRevision=b.preferenceRevision="2";
        assertSame(a,WallpaperWorks.group(data,selections).get(1).selected);
        assertSame(b,WallpaperWorks.group(data,Collections.singletonMap("variant:a:2","poster")).get(1).selected);
    }

    @Test public void canonicalTitlesAreIndependentOfFavoriteFilenames() throws Exception {
        WallpaperFeed.Item a=item("works/title/full.jpg","x"), b=item("works/title/short.jpg","y");
        a.title=b.title="先导视觉图";a.variantLabel="全幅";b.variantLabel="宽屏";a.original="old-name.jpg";
        java.util.Map<String,String> names=WallpaperWorks.localTitles(Arrays.asList(a,b),disk.getRoot());
        assertEquals("先导视觉图（全幅）",names.get(a.local(disk.getRoot()).getAbsolutePath()));
        assertEquals("先导视觉图（宽屏）",names.get(b.local(disk.getRoot()).getAbsolutePath()));
        assertEquals("old-name.jpg",a.original);
    }

    @Test public void galleryFilterKeepsTheSelectedVariant() {
        WallpaperFeed.Item a=item("works/a/still.jpg","x"), b=item("works/a/play.mp4","y"), c=item("works/c/game.mp4","z");
        a.preferred=true; a.collection=b.collection="山海风景"; c.collection="天际星光"; b.audio=true;
        List<WallpaperWorks.Work> works=WallpaperWorks.group(Arrays.asList(a,b,c),Collections.emptyMap());
        assertEquals(2,works.size());
        assertSame(a,works.get(0).selected);
        assertSame(b,works.get(0).matching("sound"));
        assertNull(works.get(1).matching("sound"));
        assertSame(c,works.get(1).matching("video"));
        assertSame(a,works.get(0).selected);
    }

    @Test public void interruptedUploadWaitsForPublicationButManualFilesStillWork() {
        WallpaperFeed.Item f=item("works/a/upl-1234567890abcdef1234.jpg","x");
        assertFalse(WallpaperWorks.published(f,false));
        assertTrue(WallpaperWorks.published(f,true));
        assertTrue(WallpaperWorks.published(item("works/a/landscape.jpg","x"),false));
        assertTrue(WallpaperWorks.published(item("upl-1234567890abcdef1234.jpg","x"),false));
    }

    @Test public void fileLimitsAndLocalPathValidation() {
        assertTrue(new WallpaperFeed.Item(PREFIX+"test.mp4","\"A\"",370255145L).supported());
        assertFalse(new WallpaperFeed.Item(PREFIX+"test.jpg","\"A\"",370255145L).supported());
        assertFalse(new WallpaperFeed.Item(PREFIX+"test.mp4","\"A\"",WallpaperFeed.MAX_VIDEO+1).supported());
        WallpaperFeed.Item invalid = item("works/z/original.jpg","B");
        invalid.original = "../other/picture.jpg";
        assertThrows(IOException.class,()->invalid.local(disk.getRoot()));
        assertFalse(WallpaperFeed.validKey(PREFIX+"_catalog.v1.json"));
    }
}
