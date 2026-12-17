package com.gathin.tvhome;

import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

public final class HttpsWallpaperSourceTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    private static final URI HOME = URI.create("https://example.org/photos/");
    private static final String FILE = "works/shore/original.jpg";
    private static final byte[] ART = {1, 2, 3, 4};
    private static final WallpaperFeed.Validator VALID = (file,item) -> {
        item.width = 100; item.height = 60;
        return true;
    };

    private static String hash(String name,byte[] data) throws Exception {
        return OssWallpaperSource.hex(MessageDigest.getInstance(name).digest(data));
    }

    private static JSONObject edition(byte[] content) throws Exception {
        JSONObject media = new JSONObject().put("file",FILE).put("bytes",content.length)
                .put("sha256",hash("SHA-256",content)).put("etag",hash("MD5",content));
        JSONObject work = new JSONObject().put("title","Shore").put("preferred","original")
                .put("variants",new JSONObject().put("original","Main"))
                .put("metadata",new JSONObject().put("original",media));
        return new JSONObject().put("version",1).put("works",new JSONObject().put("shore",work));
    }

    @Test public void addressesStayWithinOneExplicitHttpsDirectory() throws Exception {
        assertEquals("https://example.org/index.json",HttpsWallpaperSource.address("HTTPS://EXAMPLE.org:443").toString());
        assertEquals("https://example.org/photos/index.json",HttpsWallpaperSource.address("https://example.org/photos").toString());
        String custom="https://example.org:8443/photos/list.json";
        assertEquals(custom,HttpsWallpaperSource.address(custom).toString());
        for (String wrong:Arrays.asList("http://example.org/","file:///foo","https://example.org:0",
                "https://example.org:65536/","https://host:/","https://example.org/?secret=x",
                "https://guest@example.org","https://host/path#fragment","https://host/a//b",
                "https://host/a/../b","https://host/a/./b","https://host/%2e%2e/b","https://host/a\\b"))
            assertThrows(wrong,WallpaperFeed.Failure.class,()->HttpsWallpaperSource.address(wrong));
    }

    @Test public void malformedEditionsNeverCauseMediaRequests() throws Exception {
        String ok=edition(ART).toString();
        for (String bad:Arrays.asList(ok.replace(FILE,"../file.jpg"),ok.replace(FILE,"https://evil.test/image.jpg"),
                ok.replace(FILE,"works/wrong/original.jpg"),ok.replace(FILE,"works/shore/original.svg"),
                ok.replace("\"bytes\":4","\"bytes\":0"),ok.replace("\"bytes\":4","\"bytes\":10485761"),
                ok.replace("\"bytes\":4","\"bytes\":\"4\""),ok.replace("\"version\":1","\"version\":1,\"version\":1"),
                ok.replace(hash("MD5",ART),"invalid"),"{\"version\":1,\"works\":{}}")) {
            assertNotEquals(ok,bad);
            HttpsWallpaperSource source = new HttpsWallpaperSource(HOME,(url,out,limit)->{
                assertEquals(HOME.resolve("index.json"),url);
                out.write(bad.getBytes(StandardCharsets.UTF_8));
            });
            assertThrows(WallpaperFeed.Failure.class,source::list);
        }
    }

    @Test public void localOssAndHttpsCanShareAnIdAndMetadataUpdatesReuseBytes() throws Exception {
        File folder=temp.newFolder("cache");
        JSONObject catalog=edition(ART);
        List<URI> requests=new ArrayList<>();
        HttpsWallpaperSource source=new HttpsWallpaperSource(HOME,(url,out,limit)->{
            requests.add(url);
            if (url.equals(HOME.resolve("index.json"))) out.write(catalog.toString().getBytes(StandardCharsets.UTF_8));
            else {
                assertEquals(HOME.resolve(FILE),url);
                assertEquals(ART.length,limit);
                out.write(ART);
            }
        });
        String key=OssWallpaperSource.PREFIX+FILE;
        WallpaperFeed.Item local=new WallpaperFeed.Item(key,"\"a\"",4,true);
        WallpaperFeed.Item oss=new WallpaperFeed.Item(key,"\"a\"",4,false,OssWallpaperSource.digest("bucket"));
        List<WallpaperFeed.Item> saved=new ArrayList<>();
        assertEquals(1,source.refresh(folder,Arrays.asList(local,oss),VALID,saved::addAll).added);
        assertTrue(saved.contains(local));
        assertTrue(saved.contains(oss));
        List<WallpaperFeed.Item> restored=WallpaperIndex.read(WallpaperIndex.write(saved));
        assertEquals(3,WallpaperWorks.group(restored,Collections.emptyMap()).size());
        assertEquals("https",restored.get(0).source());
        assertEquals("Shore",restored.get(0).title);
        assertArrayEquals(ART,Files.readAllBytes(restored.get(0).local(folder).toPath()));
        JSONObject work=catalog.getJSONObject("works").getJSONObject("shore");
        work.put("title","New title");
        work.getJSONObject("metadata").getJSONObject("original").put("design",new JSONObject(
                "{\"layout\":\"right\",\"fit\":\"cover\",\"foreground\":\"#FFFFFF\",\"accent\":\"#E1E1E1\",\"shade\":50,\"mode\":\"auto\",\"tone\":98}"));
        saved.clear();
        WallpaperFeed.Result next=source.refresh(folder,restored,VALID,saved::addAll);
        assertEquals(0,next.downloaded);
        assertEquals(1,next.kept);
        assertEquals(3,requests.size());
        assertEquals("New title",saved.get(0).title);
        assertNotNull(saved.get(0).design);
        assertEquals(restored.get(0).workId(),saved.get(0).workId());
    }

    @Test public void failedRefreshDoesNotExposePartialFilesOrRetireThePreviousVersion() throws Exception {
        File folder=temp.newFolder("cache");
        byte[] replacement={4,3,2,1};
        List<WallpaperFeed.Item> saved=new ArrayList<>();
        HttpsWallpaperSource previous=new HttpsWallpaperSource(HOME,(url,out,limit)->
                out.write(url.getPath().endsWith(".json")?edition(ART).toString().getBytes(StandardCharsets.UTF_8):ART));
        previous.refresh(folder,Collections.emptyList(),VALID,saved::addAll);
        File old=saved.get(0).local(folder);
        JSONObject update=edition(replacement);
        HttpsWallpaperSource next=new HttpsWallpaperSource(HOME,(url,out,limit)->
                out.write(url.getPath().endsWith(".json")?update.toString().getBytes(StandardCharsets.UTF_8):replacement));
        assertThrows(IOException.class,()->next.refresh(folder,saved,VALID,items->{ throw new IOException("disk full"); }));
        assertArrayEquals(new File[]{old},folder.listFiles());
        JSONObject works=update.getJSONObject("works");
        works.put("sand",new JSONObject(works.getJSONObject("shore").toString().replace("works/shore/","works/sand/")));
        AtomicInteger downloads=new AtomicInteger();
        HttpsWallpaperSource corrupt=new HttpsWallpaperSource(HOME,(url,out,limit)->{
            if (url.getPath().endsWith(".json")) out.write(update.toString().getBytes(StandardCharsets.UTF_8));
            else out.write(downloads.incrementAndGet()==1?replacement:ART);
        });
        assertThrows(WallpaperFeed.Failure.class,()->corrupt.refresh(folder,saved,VALID,items->fail("published")));
        assertEquals(2,downloads.get());
        assertArrayEquals(new File[]{old},folder.listFiles());
        assertArrayEquals(ART,Files.readAllBytes(old.toPath()));
    }
}
